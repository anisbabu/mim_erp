-- Token number printed on every dispatch token: SC#000001. One per delivery (one warehouse, one pickup),
-- so an order collected in parts has several. Deliveries made so far are numbered oldest first.
CREATE SEQUENCE IF NOT EXISTS seq_sc;
ALTER TABLE delivery_challan ADD COLUMN token_no VARCHAR(20);
UPDATE delivery_challan d SET token_no = 'SC#' || to_char(x.n, 'FM000000')
  FROM (SELECT id, row_number() OVER (ORDER BY created_at, dc_no) AS n FROM delivery_challan) x
 WHERE x.id = d.id;
SELECT setval('seq_sc', GREATEST((SELECT count(*) FROM delivery_challan), 1), (SELECT count(*) > 0 FROM delivery_challan));
ALTER TABLE delivery_challan ALTER COLUMN token_no SET NOT NULL;
ALTER TABLE delivery_challan ADD CONSTRAINT delivery_challan_token_no_key UNIQUE (token_no);
