CREATE TABLE forge.apis (
 tenant_id uuid REFERENCES forge.tenants, id uuid DEFAULT gen_random_uuid(), name text NOT NULL,
 slug text NOT NULL, description text NOT NULL, visibility text NOT NULL CHECK(visibility IN ('PUBLIC','PRIVATE','INVITE')),
 PRIMARY KEY(tenant_id,id), UNIQUE(tenant_id,slug)
);
CREATE TABLE forge.versions (
 tenant_id uuid, id uuid DEFAULT gen_random_uuid(), api_id uuid NOT NULL, major integer NOT NULL CHECK (major>0),
 upstream text NOT NULL, spec text NOT NULL, operations jsonb NOT NULL,
 state text NOT NULL DEFAULT 'DRAFT' CHECK(state IN ('DRAFT','PUBLISHED','DEPRECATED','RETIRED')),
 revision bigint DEFAULT 0 NOT NULL,
 PRIMARY KEY(tenant_id,id), UNIQUE(tenant_id,api_id,major),
 FOREIGN KEY(tenant_id,api_id) REFERENCES forge.apis
);
CREATE TABLE forge.outbox (
 tenant_id uuid, version_id uuid, revision bigint, state text NOT NULL,
 created_at timestamptz DEFAULT now(), sent_at timestamptz,
 PRIMARY KEY(tenant_id,version_id,revision),
 FOREIGN KEY(tenant_id,version_id) REFERENCES forge.versions
);
DO $$
DECLARE t text;
BEGIN
 FOREACH t IN ARRAY ARRAY['apis','versions','outbox'] LOOP
   EXECUTE format('ALTER TABLE forge.%I ENABLE ROW LEVEL SECURITY',t);
   EXECUTE format('CREATE POLICY scoped ON forge.%I USING (tenant_id=forge.tenant()) WITH CHECK (tenant_id=forge.tenant())',t);
   EXECUTE format('GRANT SELECT,INSERT ON forge.%I TO forge_app',t);
 END LOOP;
END $$;
GRANT UPDATE(state,revision) ON forge.versions TO forge_app;
