package dev.apiforge.controlplane.identity;

import static org.springframework.http.HttpStatus.*;

import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mail.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/tenants")
@Transactional
@PreAuthorize("isAuthenticated()")
public class Identity {
  @Value("${forge.anomalies.enabled:false}")
  boolean anomaliesEnabled;

  @Value("${forge.sso.providers:}")
  String providers;

  record Sso(String provider) {}

  static String provider() {
    String claim = user().getClaimAsString("forge_idp");
    return claim == null ? "" : claim;
  }

  void checkProvider(UUID id) {
    String expected =
        db.sql("select sso_provider from forge.tenants where tenant_id=?")
            .param(id)
            .query(String.class)
            .optional()
            .orElseThrow(() -> new ResponseStatusException(NOT_FOUND));
    if (!expected.isEmpty() && !expected.equals(provider()))
      throw new ResponseStatusException(FORBIDDEN);
  }

  @PutMapping("/{id}/sso")
  void configureSso(@PathVariable UUID id, @RequestBody Sso input) {
    require(id, Role.OWNER);
    String desired = input.provider();
    if (desired == null
        || !desired.isEmpty()
            && (!desired.equals(provider())
                || !desired.matches("[a-zA-Z0-9_.-]{1,64}")
                || !Arrays.asList(providers.split(",")).contains(desired)))
      throw new ResponseStatusException(BAD_REQUEST);
    String previous =
        db.sql("select sso_provider from forge.tenants where tenant_id=? for update")
            .param(id)
            .query(String.class)
            .single();
    if (!previous.isEmpty() && !previous.equals(provider()))
      throw new ResponseStatusException(FORBIDDEN);
    if (previous.equals(desired)) return;
    db.sql("update forge.tenants set sso_provider=? where tenant_id=?")
        .params(desired, id)
        .update();
    audit("sso", id.toString(), previous, desired);
  }

  private final JdbcClient db;
  private final JavaMailSenderAdapter invitations;

  Identity(
      JdbcClient db,
      org.springframework.mail.javamail.JavaMailSender mail,
      @Value("${forge.portal}") String portal) {
    this.db = db;
    invitations =
        (email, tenant, id) -> {
          SimpleMailMessage msg = new SimpleMailMessage();
          msg.setFrom("invite@forge.test");
          msg.setTo(email);
          msg.setSubject("Join an APIForge workspace");
          msg.setText(
              "Sign in with this address and accept within 48 hours: "
                  + portal
                  + "/workspace#invite="
                  + tenant
                  + "/"
                  + id);
          mail.send(msg);
        };
  }

  interface JavaMailSenderAdapter {
    void send(String email, UUID tenant, UUID id);
  }

  public enum Role {
    OWNER,
    PUBLISHER,
    ANALYST,
    DEVELOPER
  }

  record Workspace(String name) {}

  record Invite(String email, Role role) {}

  record Change(Role role) {}

  static Jwt user() {
    return (Jwt) SecurityContextHolder.getContext().getAuthentication().getPrincipal();
  }

  public static String actor() {
    return user().getSubject();
  }

  static String email() {
    String value = user().getClaimAsString("email");
    if (!Boolean.TRUE.equals(user().getClaim("email_verified")) || value == null)
      throw new ResponseStatusException(FORBIDDEN);
    return value.toLowerCase(Locale.ROOT);
  }

  void context(UUID id) {
    email();
    db.sql("select set_config('forge.actor',?,true) as actor,set_config('forge.tenant',?,true)")
        .params(actor(), id == null ? "" : id.toString())
        .query()
        .singleRow();
  }

  public Role require(UUID id, Role... allowed) {
    context(id);
    Role role =
        db.sql("select role from forge.memberships where subject=?")
            .param(actor())
            .query(Role.class)
            .optional()
            .orElseThrow(() -> new ResponseStatusException(NOT_FOUND));
    checkProvider(id);
    if (allowed.length > 0 && !Arrays.asList(allowed).contains(role))
      throw new ResponseStatusException(FORBIDDEN);
    return role;
  }

  public void audit(String action, String target, String before, String after) {
    db.sql(
            "insert into forge.audit_log(tenant_id,actor,action,target,previous,replacement) values(forge.tenant(),?,?,?,?,?)")
        .params(actor(), action, target, before, after)
        .update();
  }

  void join(Role role) {
    db.sql("insert into forge.memberships values(forge.tenant(),?,?,?::forge.member_role)")
        .params(actor(), email(), role.name())
        .update();
    audit("join", actor(), null, role.name());
  }

  @GetMapping
  List<Map<String, Object>> list() {
    context(null);
    return db.sql(
            "select tenant_id,name,role::text,sso_provider,? AS anomalies_enabled from forge.tenants join forge.memberships using(tenant_id) order by name")
        .param(anomaliesEnabled)
        .query()
        .listOfRows();
  }

  @PostMapping
  UUID create(@RequestBody Workspace body) {
    if (body.name() == null || body.name().isBlank() || body.name().length() > 100)
      throw new ResponseStatusException(BAD_REQUEST);
    UUID id = UUID.randomUUID();
    context(id);
    db.sql("insert into forge.tenants(tenant_id,name) values(?,?)")
        .params(id, body.name().strip())
        .update();
    audit("create", id.toString(), null, body.name());
    join(Role.OWNER);
    return id;
  }

  @GetMapping("/{id}/members")
  List<Map<String, Object>> members(@PathVariable UUID id) {
    require(id, Role.OWNER);
    return db.sql("select subject,email,role::text from forge.memberships order by email")
        .query()
        .listOfRows();
  }

  @GetMapping("/{id}/audit")
  List<Map<String, Object>> history(@PathVariable UUID id) {
    require(id, Role.OWNER);
    return db.sql(
            "select actor,at,action,target,previous,replacement from forge.audit_log order by at desc limit 100")
        .query()
        .listOfRows();
  }

  @PostMapping("/{id}/invitations")
  void invite(@PathVariable UUID id, @RequestBody Invite body) {
    require(id, Role.OWNER);
    if (body.role() == null
        || body.email() == null
        || body.email().length() > 254
        || !body.email().matches("[a-zA-Z0-9._+%-]+@[a-zA-Z0-9.-]+[.][a-zA-Z]{2,}"))
      throw new ResponseStatusException(BAD_REQUEST);
    String to = body.email().toLowerCase(Locale.ROOT);
    db.sql("delete from forge.invitations where email=?").param(to).update();
    UUID token =
        db.sql(
                "insert into forge.invitations(tenant_id,email,role) values(forge.tenant(),?,?::forge.member_role) returning id")
            .params(to, body.role().name())
            .query(UUID.class)
            .single();
    audit("invite", to, null, body.role().name());
    invitations.send(to, id, token);
  }

  @PostMapping("/{id}/accept")
  void accept(@PathVariable UUID id, @RequestBody UUID token) {
    context(id);
    checkProvider(id);
    Role role =
        db.sql(
                "delete from forge.invitations where id=? and email=? and expires>now() returning role")
            .params(token, email())
            .query(Role.class)
            .optional()
            .orElseThrow(() -> new ResponseStatusException(NOT_FOUND));
    if (db.sql("select count(*) from forge.memberships where subject=?")
            .param(actor())
            .query(Integer.class)
            .single()
        > 0) throw new ResponseStatusException(CONFLICT);
    join(role);
  }

  @PutMapping("/{id}/members/{subject}")
  void change(@PathVariable UUID id, @PathVariable String subject, @RequestBody Change body) {
    require(id, Role.OWNER);
    if (subject.equals(actor()) || body.role() == null)
      throw new ResponseStatusException(BAD_REQUEST);
    String old =
        db.sql("select role from forge.memberships where subject=? for update")
            .param(subject)
            .query(String.class)
            .optional()
            .orElseThrow(() -> new ResponseStatusException(NOT_FOUND));
    db.sql("update forge.memberships set role=?::forge.member_role where subject=?")
        .params(body.role().name(), subject)
        .update();
    audit("role", subject, old, body.role().name());
  }
}
