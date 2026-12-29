ALTER TABLE forge.tenants ADD COLUMN sso_provider text NOT NULL DEFAULT '';
GRANT UPDATE(sso_provider) ON forge.tenants TO forge_app;
