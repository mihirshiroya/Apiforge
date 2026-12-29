ALTER TABLE forge.versions ADD COLUMN examples jsonb NOT NULL DEFAULT '{}';
CREATE OR REPLACE VIEW forge.pending_routes AS
SELECT v.tenant_id, v.id, v.revision, json_build_object(
 'tenant',v.tenant_id,'id',v.id,'slug',a.slug,'major',v.major,'upstream',v.upstream,
 'deprecated',extract(epoch from v.deprecated_at)::bigint,'examples',v.examples,'policy',v.policy,'operations',v.operations,'state',v.state,'revision',v.revision)::text AS payload
FROM forge.versions v JOIN forge.apis a ON a.tenant_id=v.tenant_id AND a.id=v.api_id
JOIN forge.outbox o ON (o.tenant_id,o.version_id,o.revision)=(v.tenant_id,v.id,v.revision)
WHERE o.sent_at IS NULL;
