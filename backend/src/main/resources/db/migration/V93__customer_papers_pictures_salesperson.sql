-- Salesperson flag: who may be picked as a customer's salesperson.
ALTER TABLE employee ADD COLUMN salesperson BOOLEAN NOT NULL DEFAULT false;
UPDATE employee e SET salesperson = true
 WHERE e.designation = 'Salesperson' OR EXISTS (SELECT 1 FROM customer c WHERE c.salesperson_id = e.id);

-- Identity papers and security cheque. Kept apart from customer on purpose: the customer list is
-- readable by every user, these are not.
CREATE TABLE customer_papers (
    customer_id            UUID PRIMARY KEY REFERENCES customer (id) ON DELETE CASCADE,
    nid                    VARCHAR(40),
    dob                    DATE,
    trade_license          VARCHAR(60),
    tin                    VARCHAR(40),
    bin                    VARCHAR(40),
    security_cheque_no     VARCHAR(60),
    security_cheque_bank   VARCHAR(160),
    security_cheque_date   DATE,
    security_cheque_amount NUMERIC(16,2) CHECK (security_cheque_amount >= 0)
);

-- One picture per owner and kind.
CREATE TABLE picture (
    id           UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    employee_id  UUID REFERENCES employee (id) ON DELETE CASCADE,
    customer_id  UUID REFERENCES customer (id) ON DELETE CASCADE,
    kind         VARCHAR(10) NOT NULL CHECK (kind IN ('PHOTO', 'CHEQUE')),
    content_type VARCHAR(40) NOT NULL,
    picture_data BYTEA       NOT NULL,
    updated_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    CHECK ((employee_id IS NULL) <> (customer_id IS NULL)),
    UNIQUE (employee_id, kind),
    UNIQUE (customer_id, kind)
);

-- The audit log records that a picture changed, not the picture itself.
CREATE OR REPLACE FUNCTION audit_mask(j jsonb) RETURNS jsonb AS $$
    SELECT CASE WHEN j IS NULL THEN NULL ELSE coalesce((
        SELECT jsonb_object_agg(e.key,
                   CASE WHEN e.value = 'null'::jsonb THEN e.value
                        WHEN e.key = 'picture_data' THEN '"(picture)"'::jsonb
                        WHEN e.key ~* '(password|passwd|secret|token|api_?key|credential|hash)' THEN '"***"'::jsonb
                        WHEN e.key = 'value' AND (j ->> 'key') ~* '(password|passwd|secret|token|api_?key|credential|hash)' THEN '"***"'::jsonb
                        ELSE e.value END)
          FROM jsonb_each(j) e), '{}'::jsonb) END
$$ LANGUAGE sql IMMUTABLE;
