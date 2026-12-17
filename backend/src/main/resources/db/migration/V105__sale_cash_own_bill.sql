-- Money taken for a cash / bank order pays that order's own deliveries. Until now it was matched to the customer's
-- oldest open bill, so an old credit bill looked paid and the cash sale looked unpaid. Undo those automatic matches
-- and match each order's money to its own bills. Journals and balances do not change; hand-made matches are kept.
CREATE TEMP TABLE sale_cash ON COMMIT DROP AS
SELECT i.id, i.account_id, i.source_id AS so_id
FROM party_item i JOIN journal_entry je ON je.id = i.journal_id AND je.reversal_of IS NULL
WHERE i.kind = 'CREDIT' AND i.source_type = 'SALES_DELIVERY' AND NOT i.hold_auto;

CREATE TEMP TABLE order_bill ON COMMIT DROP AS
SELECT i.id, i.account_id, COALESCE(dc.so_id, i.source_id) AS so_id, i.doc_date, i.created_at
FROM party_item i LEFT JOIN delivery_challan dc ON dc.id = i.source_id
WHERE i.kind = 'BILL' AND i.source_type = 'SALES_DELIVERY' AND NOT i.hold_auto;

DELETE FROM bill_allocation x USING sale_cash c
WHERE x.credit_id = c.id AND NOT x.manual
  AND NOT EXISTS (SELECT 1 FROM order_bill b WHERE b.id = x.bill_id AND b.so_id = c.so_id);

DO $$
DECLARE p record; take numeric(16,2);
BEGIN
  FOR p IN SELECT b.id AS bill, c.id AS credit FROM sale_cash c JOIN order_bill b ON b.so_id = c.so_id AND b.account_id = c.account_id
           ORDER BY b.doc_date, b.created_at LOOP
    SELECT LEAST(
      (SELECT amount FROM party_item WHERE id = p.bill)   - COALESCE((SELECT SUM(amount) FROM bill_allocation WHERE bill_id = p.bill), 0),
      (SELECT amount FROM party_item WHERE id = p.credit) - COALESCE((SELECT SUM(amount) FROM bill_allocation WHERE credit_id = p.credit), 0)) INTO take;
    IF take > 0 THEN
      INSERT INTO bill_allocation (bill_id, credit_id, amount, created_by) VALUES (p.bill, p.credit, take, 'system');
    END IF;
  END LOOP;
END $$;
