-- Purchase orders can be edited, cancelled or closed short (Manager / Admin, with a reason).
-- qty_closed: the part of a line that will never come, taken off the balance by "Close the rest".
ALTER TABLE po_line ADD COLUMN qty_closed NUMERIC(16,2) NOT NULL DEFAULT 0 CHECK (qty_closed >= 0);
ALTER TABLE po_line DROP CONSTRAINT chk_balance_range;
ALTER TABLE po_line ADD CONSTRAINT chk_balance_range CHECK (qty_balance >= 0 AND qty_balance + qty_closed <= qty_ordered);
-- revision: times the order was edited; change_reason: why it was last edited, cancelled or closed
ALTER TABLE purchase_order ADD COLUMN revision INTEGER NOT NULL DEFAULT 0;
ALTER TABLE purchase_order ADD COLUMN change_reason VARCHAR(255);
