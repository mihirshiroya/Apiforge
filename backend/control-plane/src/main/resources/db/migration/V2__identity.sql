CREATE ROLE forge_app LOGIN PASSWORD 'local-app-only' NOSUPERUSER NOBYPASSRLS;
GRANT USAGE ON SCHEMA forge TO forge_app;
CREATE TYPE forge.member_role AS ENUM ('OWNER','PUBLISHER','ANALYST','DEVELOPER');
CREATE TABLE forge.tenants (
 tenant_id uuid PRIMARY KEY, name text NOT NULL
);
CREATE TABLE forge.memberships (
 tenant_id uuid REFERENCES forge.tenants, subject text NOT NULL, email text NOT NULL,
 role forge.member_role NOT NULL, PRIMARY KEY(tenant_id,subject)
);
CREATE TABLE forge.invitations (
 tenant_id uuid REFERENCES forge.tenants, id uuid DEFAULT gen_random_uuid(),
 email text NOT NULL, role forge.member_role NOT NULL, expires timestamptz DEFAULT now()+interval '48 hours',
 PRIMARY KEY(tenant_id,id), UNIQUE(tenant_id,email)
);
CREATE TABLE forge.audit_log (
 tenant_id uuid REFERENCES forge.tenants, actor text NOT NULL,
 at timestamptz DEFAULT clock_timestamp(), action text NOT NULL, target text NOT NULL,
 previous text, replacement text
);
CREATE FUNCTION forge.tenant() RETURNS uuid LANGUAGE sql STABLE AS
$$ SELECT nullif(current_setting('forge.tenant',true),'')::uuid $$;
DO $$
DECLARE t text;
BEGIN
 FOREACH t IN ARRAY ARRAY['tenants','memberships','invitations','audit_log'] LOOP
   EXECUTE format('ALTER TABLE forge.%I ENABLE ROW LEVEL SECURITY',t);
   EXECUTE format('CREATE POLICY scoped ON forge.%I USING (tenant_id=forge.tenant()) WITH CHECK (tenant_id=forge.tenant())',t);
 END LOOP;
END $$;
CREATE POLICY own_memberships ON forge.memberships FOR SELECT
 USING (forge.tenant() IS NULL AND subject=current_setting('forge.actor',true));
CREATE POLICY own_workspaces ON forge.tenants FOR SELECT
 USING (forge.tenant() IS NULL AND tenant_id IN (SELECT tenant_id FROM forge.memberships));
GRANT SELECT,INSERT ON forge.tenants,forge.memberships,forge.invitations,forge.audit_log TO forge_app;
GRANT UPDATE(role) ON forge.memberships TO forge_app;
GRANT DELETE ON forge.invitations TO forge_app;
