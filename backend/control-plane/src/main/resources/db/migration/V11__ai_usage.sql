ALTER TABLE forge.usage_hourly
 ADD COLUMN input_tokens bigint NOT NULL DEFAULT 0 CHECK(input_tokens>=0),
 ADD COLUMN output_tokens bigint NOT NULL DEFAULT 0 CHECK(output_tokens>=0);
GRANT UPDATE(input_tokens,output_tokens) ON forge.usage_hourly TO forge_app;
ALTER TABLE forge.invoices
 ADD COLUMN input_tokens bigint NOT NULL DEFAULT 0 CHECK(input_tokens>=0),
 ADD COLUMN output_tokens bigint NOT NULL DEFAULT 0 CHECK(output_tokens>=0);
