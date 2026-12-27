CREATE VIEW forge.pending_routes AS
SELECT v.tenant_id, v.id, v.revision, json_build_object(
 'tenant',v.tenant_id,'id',v.id,'slug',a.slug,'major',v.major,'upstream',v.upstream,
 'operations',v.operations,'state',v.state,'revision',v.revision)::text AS payload
FROM forge.versions v JOIN forge.apis a ON a.tenant_id=v.tenant_id AND a.id=v.api_id
JOIN forge.outbox o ON (o.tenant_id,o.version_id,o.revision)=(v.tenant_id,v.id,v.revision)
WHERE o.sent_at IS NULL;
CREATE ROLE forge_relay LOGIN PASSWORD 'local-relay-only' NOSUPERUSER NOBYPASSRLS;
GRANT USAGE ON SCHEMA forge TO forge_relay;
GRANT SELECT ON forge.pending_routes TO forge_relay;
CREATE FUNCTION forge.delivered(t uuid,v uuid,r bigint) RETURNS void LANGUAGE sql SECURITY DEFINER SET search_path=pg_catalog AS
$$ UPDATE forge.outbox SET sent_at=now() WHERE tenant_id=t AND version_id=v AND revision<=r AND sent_at IS NULL $$;
REVOKE ALL ON FUNCTION forge.delivered FROM PUBLIC;
GRANT EXECUTE ON FUNCTION forge.delivered TO forge_relay;
