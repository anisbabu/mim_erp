-- Sales orders can be edited, cancelled or closed short (Manager / Admin, with a reason).
ALTER TABLE sales_order ADD COLUMN revision INTEGER NOT NULL DEFAULT 0;     -- times edited; the invoice then prints "Revised"
ALTER TABLE sales_order ADD COLUMN change_reason VARCHAR(255);              -- why it was last edited, cancelled or closed

-- A reversed entry and its reversal cancel out: neither is a bill the customer has to pay.
CREATE OR REPLACE VIEW customer_invoice AS
SELECT i.id AS item_id,
    i.party_id AS customer_id,
    i.source_type,
    i.source_id,
    i.doc_no,
    i.doc_date,
    i.due_date,
    i.amount,
    i.amount - COALESCE((SELECT sum(x.amount) FROM bill_allocation x WHERE x.bill_id = i.id), 0) AS open_amount,
    COALESCE(so.id, dcso.id) AS so_id,
    COALESCE(so.so_no, dcso.so_no) AS so_no,
    dc.dc_no
FROM party_item i
    LEFT JOIN sales_order so ON i.source_type IN ('SALES_DELIVERY', 'SALES_INVOICE') AND so.id = i.source_id
    LEFT JOIN delivery_challan dc ON i.source_type = 'SALES_DELIVERY' AND dc.id = i.source_id
    LEFT JOIN sales_order dcso ON dcso.id = dc.so_id
WHERE i.party_type = 'CUSTOMER' AND i.kind = 'BILL'
  AND NOT EXISTS (SELECT 1 FROM journal_entry je WHERE je.id = i.journal_id
                  AND (je.reversed_by IS NOT NULL OR je.reversal_of IS NOT NULL));
