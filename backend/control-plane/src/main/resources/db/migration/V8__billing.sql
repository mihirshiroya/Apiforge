CREATE VIEW forge.billing_workspaces AS SELECT tenant_id FROM forge.tenants;
GRANT SELECT ON forge.billing_workspaces TO forge_relay;
ALTER TABLE forge.plans ADD COLUMN pricing text NOT NULL DEFAULT '{}';
ALTER TABLE forge.subscriptions ADD COLUMN started timestamptz DEFAULT now(), ADD COLUMN ended timestamptz;
UPDATE forge.subscriptions SET started=null WHERE status='PENDING';
UPDATE forge.subscriptions SET ended=now() WHERE status='CANCELLED';
CREATE FUNCTION forge.active_dates() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF NEW.status='PENDING' THEN NEW.started=null; END IF;
 IF NEW.status='ACTIVE' THEN NEW.started=coalesce(NEW.started,now()); END IF;
 IF NEW.status='CANCELLED' THEN NEW.ended=now(); END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER dates BEFORE INSERT OR UPDATE ON forge.subscriptions FOR EACH ROW EXECUTE FUNCTION forge.active_dates();
CREATE TABLE forge.usage_hourly(
 tenant_id uuid,subscription_id uuid,hour bigint,calls bigint NOT NULL,
 PRIMARY KEY(tenant_id,subscription_id,hour),FOREIGN KEY(tenant_id,subscription_id) REFERENCES forge.subscriptions);
CREATE TABLE forge.invoices(
 tenant_id uuid,id uuid DEFAULT gen_random_uuid(),subscription_id uuid NOT NULL,period date NOT NULL,
 calls bigint NOT NULL,pricing text NOT NULL,total numeric(24,2) NOT NULL CHECK(total>=0),currency text DEFAULT 'USD',
 issued timestamptz DEFAULT now(),PRIMARY KEY(tenant_id,id),UNIQUE(tenant_id,subscription_id,period),
 FOREIGN KEY(tenant_id,subscription_id) REFERENCES forge.subscriptions);
CREATE TABLE forge.adjustments(
 tenant_id uuid,id uuid,invoice uuid NOT NULL,amount numeric(24,2) NOT NULL CHECK(amount>0),
 kind text NOT NULL CHECK(kind IN ('payment','credit')),reason text NOT NULL,created timestamptz DEFAULT now(),
 PRIMARY KEY(tenant_id,id),FOREIGN KEY(tenant_id,invoice) REFERENCES forge.invoices);
DO $$
DECLARE t text;
BEGIN
 FOREACH t IN ARRAY ARRAY['usage_hourly','invoices','adjustments'] LOOP
   EXECUTE format('ALTER TABLE forge.%I ENABLE ROW LEVEL SECURITY',t);
   EXECUTE format('CREATE POLICY scoped ON forge.%I USING (tenant_id=forge.tenant()) WITH CHECK (tenant_id=forge.tenant())',t);
   EXECUTE format('GRANT SELECT,INSERT ON forge.%I TO forge_app',t);
 END LOOP;
END $$;
GRANT UPDATE(calls) ON forge.usage_hourly TO forge_app;
