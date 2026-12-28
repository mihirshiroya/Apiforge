CREATE TABLE forge.deliveries(
 tenant_id uuid REFERENCES forge.tenants, id uuid DEFAULT gen_random_uuid(),
 event text NOT NULL, destination text NOT NULL, message text NOT NULL,
 attempts integer NOT NULL DEFAULT 0, due timestamptz DEFAULT now(), delivered timestamptz,
 PRIMARY KEY(tenant_id,id), UNIQUE(tenant_id,event,destination)
);
ALTER TABLE forge.deliveries ENABLE ROW LEVEL SECURITY;
CREATE POLICY scoped ON forge.deliveries USING(tenant_id=forge.tenant()) WITH CHECK(tenant_id=forge.tenant());
GRANT SELECT,INSERT,UPDATE ON forge.deliveries TO forge_app;
ALTER TABLE forge.versions ADD COLUMN deprecated_at timestamptz;
GRANT UPDATE(deprecated_at) ON forge.versions TO forge_app;
CREATE OR REPLACE VIEW forge.pending_routes AS
SELECT v.tenant_id, v.id, v.revision, json_build_object(
 'tenant',v.tenant_id,'id',v.id,'slug',a.slug,'major',v.major,'upstream',v.upstream,
 'deprecated',extract(epoch from v.deprecated_at)::bigint,'policy',v.policy,'operations',v.operations,'state',v.state,'revision',v.revision)::text AS payload
FROM forge.versions v JOIN forge.apis a ON a.tenant_id=v.tenant_id AND a.id=v.api_id
JOIN forge.outbox o ON (o.tenant_id,o.version_id,o.revision)=(v.tenant_id,v.id,v.revision)
WHERE o.sent_at IS NULL;
