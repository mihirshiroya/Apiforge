package dev.apiforge.controlplane.billing;

import static dev.apiforge.controlplane.identity.Identity.Role.*;
import static org.springframework.http.HttpStatus.*;

import dev.apiforge.common.Grant;
import dev.apiforge.controlplane.identity.Identity;
import java.io.*;
import java.math.BigDecimal;
import java.security.MessageDigest;
import java.util.*;
import org.apache.pdfbox.pdmodel.*;
import org.apache.pdfbox.pdmodel.font.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/tenants/{t}/invoices")
@Transactional
class Invoices {
  final JdbcClient db;
  final Identity identity;
  final String key;

  Invoices(JdbcClient db, Identity identity, @Value("${forge.payment-key:}") String key) {
    this.db = db;
    this.identity = identity;
    this.key = key;
  }

  @GetMapping
  public List<Map<String, Object>> list(@PathVariable UUID t) {
    var role = identity.require(t);
    return db.sql(
            """
 select i.*,i.total-coalesce((select sum(amount) from forge.adjustments where invoice=i.id),0) due,
 coalesce((select sum(amount) from forge.adjustments where invoice=i.id and kind='payment'),0) paid,
 a.subject=? as mine from forge.invoices i join forge.subscriptions s on i.subscription_id=s.id join forge.applications a on a.id=s.app_id
 where a.subject=? or ? order by period desc
 """)
        .params(Identity.actor(), Identity.actor(), role != DEVELOPER)
        .query()
        .listOfRows();
  }

  Map<String, Object> invoice(UUID t, UUID id) {
    return list(t).stream()
        .filter(i -> id.equals(i.get("id")))
        .findFirst()
        .orElseThrow(() -> new ResponseStatusException(NOT_FOUND));
  }

  record Event(UUID id, BigDecimal amount, String reason) {}

  @PostMapping("/{id}/credit")
  public void credit(@PathVariable UUID t, @PathVariable UUID id, @RequestBody Event e) {
    identity.require(t, OWNER);
    apply(t, id, e, "credit");
  }

  @PostMapping("/{id}/test-payment")
  public void pay(@PathVariable UUID t, @PathVariable UUID id) {
    var i = invoice(t, id);
    if (!Boolean.TRUE.equals(i.get("mine")) || key.length() < 32)
      throw new ResponseStatusException(FORBIDDEN);
    var event = new Event(UUID.randomUUID(), (BigDecimal) i.get("due"), "Simulated payment");
    webhook(t, id, event, signature(t, id, event));
  }

  String signature(UUID t, UUID id, Event e) {
    return Grant.digest(t + "|" + id + "|" + e.id() + "|" + e.amount() + "|" + e.reason(), key);
  }

  @PostMapping("/{id}/payment-event")
  public void webhook(
      @PathVariable UUID t,
      @PathVariable UUID id,
      @RequestBody Event e,
      @RequestHeader("X-Signature") String signature) {
    identity.require(t);
    if (key.length() < 32
        || !MessageDigest.isEqual(signature(t, id, e).getBytes(), signature.getBytes()))
      throw new ResponseStatusException(FORBIDDEN);
    apply(t, id, e, "payment");
  }

  void apply(UUID t, UUID id, Event e, String kind) {
    db.sql("select pg_advisory_xact_lock(hashtext(?))").param(id.toString()).query().singleRow();
    var i = invoice(t, id);
    if (e.id() == null
        || e.amount() == null
        || e.amount().scale() > 2
        || e.amount().signum() <= 0
        || e.reason() == null
        || e.reason().isBlank()) throw new ResponseStatusException(BAD_REQUEST);
    if (db.sql(
                "select count(*) from forge.adjustments where id=? and invoice=? and amount=? and kind=?")
            .params(e.id(), id, e.amount(), kind)
            .query(Integer.class)
            .single()
        > 0) return;
    if (e.amount().compareTo((BigDecimal) i.get("due")) > 0)
      throw new ResponseStatusException(CONFLICT);
    db.sql(
            "insert into forge.adjustments(tenant_id,id,invoice,amount,kind,reason) values(forge.tenant(),?,?,?,?,?)")
        .params(e.id(), id, e.amount(), kind, e.reason())
        .update();
    identity.audit(
        kind,
        id.toString(),
        i.get("due").toString(),
        ((BigDecimal) i.get("due")).subtract(e.amount()).toString());
  }

  @GetMapping(value = "/{id}/pdf", produces = "application/pdf")
  public byte[] pdf(@PathVariable UUID t, @PathVariable UUID id) throws IOException {
    var i = invoice(t, id);
    try (var doc = new PDDocument();
        var out = new ByteArrayOutputStream()) {
      var page = new PDPage();
      doc.addPage(page);
      try (var content = new PDPageContentStream(doc, page)) {
        content.beginText();
        content.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
        content.newLineAtOffset(44, 740);
        for (String line :
            List.of(
                "APIForge invoice " + id,
                "Subscription " + i.get("subscription_id"),
                "Period " + i.get("period"),
                "Billable requests " + i.get("calls"),
                "Input tokens "
                    + i.get("input_tokens")
                    + "   Output tokens "
                    + i.get("output_tokens"),
                "Total USD " + i.get("total"))) {
          content.showText(line);
          content.newLineAtOffset(0, -25);
        }
        content.endText();
      }
      doc.save(out);
      return out.toByteArray();
    }
  }
}
