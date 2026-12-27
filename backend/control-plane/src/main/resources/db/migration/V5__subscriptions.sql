CREATE TABLE forge.applications (
 tenant_id uuid REFERENCES forge.tenants, id uuid DEFAULT gen_random_uuid(), subject text NOT NULL,name text NOT NULL, PRIMARY KEY(tenant_id,id)
);
CREATE TABLE forge.plans (
 tenant_id uuid, id uuid DEFAULT gen_random_uuid(), version_id uuid NOT NULL, name text NOT NULL, approval boolean NOT NULL,
 PRIMARY KEY(tenant_id,id), FOREIGN KEY(tenant_id,version_id) REFERENCES forge.versions
);
CREATE TABLE forge.subscriptions (
 tenant_id uuid,id uuid DEFAULT gen_random_uuid(), app_id uuid NOT NULL, plan_id uuid NOT NULL,
 status text NOT NULL CHECK(status IN ('PENDING','ACTIVE','SUSPENDED','CANCELLED')),
 PRIMARY KEY(tenant_id,id), UNIQUE(tenant_id,app_id,plan_id),
 FOREIGN KEY(tenant_id,app_id) REFERENCES forge.applications, FOREIGN KEY(tenant_id,plan_id) REFERENCES forge.plans
);
CREATE TABLE forge.api_keys (
 tenant_id uuid,id uuid, subscription_id uuid NOT NULL, digest text NOT NULL, environment text NOT NULL,
 methods text NOT NULL, expires timestamptz NOT NULL, revoked boolean NOT NULL DEFAULT false,
 PRIMARY KEY(tenant_id,id), FOREIGN KEY(tenant_id,subscription_id) REFERENCES forge.subscriptions
);
DO $$
DECLARE t text;
BEGIN
 FOREACH t IN ARRAY ARRAY['applications','plans','subscriptions','api_keys'] LOOP
   EXECUTE format('ALTER TABLE forge.%I ENABLE ROW LEVEL SECURITY',t);
   EXECUTE format('CREATE POLICY scoped ON forge.%I USING (tenant_id=forge.tenant()) WITH CHECK (tenant_id=forge.tenant())',t);
   EXECUTE format('GRANT SELECT,INSERT ON forge.%I TO forge_app',t);
 END LOOP;
END $$;
GRANT UPDATE(status) ON forge.subscriptions TO forge_app;
GRANT UPDATE(expires,revoked) ON forge.api_keys TO forge_app;
