package dev.apiforge.controlplane.access;

import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
class PublicCatalog {
  private final JdbcClient db;

  PublicCatalog(JdbcClient db) {
    this.db = db;
  }

  @GetMapping("/api/catalog/{tenant}")
  @Transactional(readOnly = true)
  public List<Map<String, Object>> catalog(@PathVariable UUID tenant) {
    db.sql("select set_config('forge.tenant',?,true)").param(tenant.toString()).query().singleRow();
    return db.sql(
            "select a.name,a.slug,a.description,v.major,p.name as plan,p.approval from forge.apis a join forge.versions v on v.api_id=a.id join forge.plans p on p.version_id=v.id where a.visibility='PUBLIC' and v.state='PUBLISHED' order by a.slug,v.major")
        .query()
        .listOfRows();
  }
}
