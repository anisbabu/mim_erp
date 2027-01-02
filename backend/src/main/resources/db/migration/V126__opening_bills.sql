-- Unpaid bills of the old software, by their own number. Together they are part of the customer's opening
-- balance: nothing is posted from here. BillService turns each into an open bill, the rest stays "OPENING".
CREATE TABLE opening_bill (
    id                 UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    account_id         UUID          NOT NULL REFERENCES account(id),          -- the customer's ledger
    financial_year_id  UUID          NOT NULL REFERENCES financial_year(id),   -- year of the opening balance
    bill_no            VARCHAR(40)   NOT NULL,
    ref_no             VARCHAR(40),
    bill_date          DATE          NOT NULL,
    due_date           DATE          NOT NULL,
    amount             NUMERIC(16,2) NOT NULL CHECK (amount > 0),
    created_at         TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CHECK (due_date >= bill_date)
);
CREATE UNIQUE INDEX uq_opening_bill_no ON opening_bill(account_id, financial_year_id, lower(bill_no));

-- Money the old software had already received on the bill: for information, never posted.
CREATE TABLE opening_bill_receipt (
    id               UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    opening_bill_id  UUID          NOT NULL REFERENCES opening_bill(id) ON DELETE CASCADE,
    receipt_no       VARCHAR(40),
    receipt_date     DATE,
    amount           NUMERIC(16,2) NOT NULL CHECK (amount > 0)
);
CREATE INDEX idx_opening_bill_receipt ON opening_bill_receipt(opening_bill_id);

ALTER TABLE party_item ADD COLUMN opening_bill_id UUID REFERENCES opening_bill(id) ON DELETE CASCADE;
