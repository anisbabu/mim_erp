-- Every shop has its own cash: a ledger beside Cash (1000). The office gives money with a contra voucher;
-- shop expenses and products bought from outside shops are paid from it.
-- "Cash in Hand" was added by hand on the office's database; a new database has only Current Assets.
INSERT INTO account_group (code, name, name_bn, nature, parent_id)
SELECT 'A-CH', 'Cash in Hand', 'হাতে নগদ', 'ASSET', (SELECT id FROM account_group WHERE code = 'A-CA')
 WHERE NOT EXISTS (SELECT 1 FROM account_group WHERE code = 'A-CH');
UPDATE account SET group_id = (SELECT id FROM account_group WHERE code = 'A-CH')
 WHERE code = '1000' AND group_id = (SELECT id FROM account_group WHERE code = 'A-CA');

ALTER TABLE shop ADD COLUMN cash_account_id UUID REFERENCES account(id);

INSERT INTO account (code, name, name_bn, type, group_id)
SELECT left('CASH-' || s.code, 20), left('Shop Cash - ' || s.name, 120), left('দোকানের নগদ - ' || coalesce(s.name_bn, s.name), 200), 'ASSET',
       (SELECT id FROM account_group WHERE code = 'A-CH')
  FROM shop s
ON CONFLICT (code) DO NOTHING;
UPDATE shop s SET cash_account_id = a.id FROM account a WHERE a.code = left('CASH-' || s.code, 20);

-- the shop a purchase was made for; empty for a normal purchase
ALTER TABLE purchase_order ADD COLUMN shop_id UUID REFERENCES shop(id);
CREATE INDEX idx_po_shop ON purchase_order (shop_id, order_date) WHERE shop_id IS NOT NULL;

-- the voucher of a shop expense; a wrong one is cancelled (its posting reversed), never deleted
ALTER TABLE petty_cash_voucher
    ADD COLUMN status VARCHAR(12) NOT NULL DEFAULT 'POSTED' CHECK (status IN ('POSTED', 'CANCELLED')),
    ADD COLUMN cancel_reason VARCHAR(255),
    ADD COLUMN created_by UUID REFERENCES app_user(id);
