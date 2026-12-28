package dev.apiforge.controlplane.reporting;

import dev.apiforge.common.Grant;
import dev.apiforge.controlplane.identity.Identity;
import java.net.*;
import java.net.http.*;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;

@RestController
class Notifications {
  final JdbcClient db, discovery;
  final TransactionTemplate tx;
  final StringRedisTemplate redis;
  final JavaMailSender mail;
  final Environment env;
  final Identity identity;
  final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();

  Notifications(
      JdbcClient db,
      TransactionTemplate tx,
      StringRedisTemplate redis,
      JavaMailSender mail,
      Environment env,
      Identity identity,
      @Value("${spring.datasource.url}") String url,
      @Value("${forge.relay-password:local-relay-only}") String pass) {
    this.db = db;
    this.tx = tx;
    this.redis = redis;
    this.mail = mail;
    this.env = env;
    this.identity = identity;
    discovery = JdbcClient.create(new DriverManagerDataSource(url, "forge_relay", pass));
  }

  @Transactional
  @GetMapping("/api/v1/tenants/{tenant}/deliveries")
  public List<Map<String, Object>> history(@PathVariable UUID tenant) {
    identity.require(tenant, Identity.Role.OWNER);
    return db.sql(
            "select event,destination,attempts,delivered from forge.deliveries order by due desc limit 100")
        .query()
        .listOfRows();
  }

  @Scheduled(fixedDelay = 60000)
  void poll() {
    for (UUID t :
        discovery.sql("select tenant_id from forge.billing_workspaces").query(UUID.class).list()) {
      tx.executeWithoutResult(
          s -> {
            db.sql("select set_config('forge.tenant',?,true)")
                .param(t.toString())
                .query()
                .singleRow();
            for (var r :
                db.sql(
                        "select s.id,p.quota,m.email,v.state,v.id as version from forge.subscriptions s join forge.plans p on p.id=s.plan_id join forge.versions v on v.id=p.version_id join forge.applications a on a.id=s.app_id join forge.memberships m on m.subject=a.subject where s.status='ACTIVE'")
                    .query()
                    .listOfRows()) {
              var id = (UUID) r.get("id");
              String usage = Grant.usage(t, id);
              String count = redis.opsForValue().get(usage);
              if (count != null)
                for (int percent : List.of(50, 80, 100)) {
                  if (Long.parseLong(count) * 100
                      >= ((Number) r.get("quota")).longValue() * percent)
                    enqueue(
                        t,
                        r.get("email"),
                        usage + ":" + percent,
                        "Subscription " + id + " reached " + percent + "% of monthly quota.");
                }
              if ("DEPRECATED".equals(r.get("state")))
                enqueue(
                    t,
                    r.get("email"),
                    "deprecated:" + id,
                    "API version "
                        + r.get("version")
                        + " is deprecated. Migrate within 90 days of deprecation.");
            }
            for (var row :
                db.sql(
                        "select * from forge.deliveries where delivered is null and attempts<6 and due<=now() order by due limit 10 for update skip locked")
                    .query()
                    .listOfRows()) {
              boolean ok = send(t, row);
              db.sql(
                      "update forge.deliveries set attempts=attempts+1,due=now()+interval '1 minute'*power(2,attempts),delivered=case when ? then now() end where id=?")
                  .params(ok, row.get("id"))
                  .update();
            }
          });
    }
  }

  void enqueue(UUID t, Object email, String event, String text) {
    for (Object target : List.of(email, "webhook")) {
      if (target.equals("webhook") && env.getProperty("forge.hooks." + t + ".url") == null)
        continue;
      db.sql(
              "insert into forge.deliveries(tenant_id,event,destination,message) values(forge.tenant(),?,?,?) on conflict do nothing")
          .params(event, target, text)
          .update();
    }
  }

  boolean send(UUID t, Map<String, Object> row) {
    try {
      String address = row.get("destination").toString(), text = row.get("message").toString();
      if (address.equals("webhook")) {
        String prefix = "forge.hooks." + t;
        URI url = URI.create(env.getRequiredProperty(prefix + ".url"));
        if (!"https".equals(url.getScheme())) return false;
        String body = row.get("id") + "\n" + text;
        var request =
            HttpRequest.newBuilder(url)
                .timeout(Duration.ofSeconds(3))
                .header(
                    "X-Forge-Signature",
                    Grant.digest(body, env.getRequiredProperty(prefix + ".secret")))
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        return client.send(request, HttpResponse.BodyHandlers.discarding()).statusCode() / 100 == 2;
      }
      var msg = new SimpleMailMessage();
      msg.setTo(address);
      msg.setFrom("alerts@forge.test");
      msg.setSubject("APIForge subscription notice");
      msg.setText(text);
      mail.send(msg);
      return true;
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return false;
    } catch (Exception failure) {
      return false;
    }
  }
}
