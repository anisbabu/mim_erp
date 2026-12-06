-- A Service line (e.g. Pasting/lamination labor) has no FIFO stock layer, so its cost can't be read
-- off a layer later: it's typed in at sale time as what's owed to whichever outside vendor does the
-- work, and posts to that vendor's own payable ledger instead of Inventory/COGS.
ALTER TABLE so_line ADD COLUMN service_cost NUMERIC(16,2);
ALTER TABLE so_line ADD COLUMN service_supplier_id UUID REFERENCES supplier(id);

ALTER TABLE dc_line ADD COLUMN service_supplier_id UUID REFERENCES supplier(id);

INSERT INTO account (code, name, name_bn, type, group_id, is_system)
SELECT '5050', 'Subcontract / Service Cost', 'সাব-কন্ট্রাক্ট/সার্ভিস খরচ', 'EXPENSE',
       (SELECT group_id FROM account WHERE code = '5000'), true
WHERE NOT EXISTS (SELECT 1 FROM account WHERE code = '5050');
