-- A sale can now be paid by bank transfer, not just cash or on credit — same Cash/Bank split
-- receipts and payments already have (see CashService.voucher). cash_account records which bank
-- ledger was picked when payment_mode = 'BANK'; null = use the account flagged default_deposit.
ALTER TABLE sales_order DROP CONSTRAINT chk_so_paymode;
ALTER TABLE sales_order ADD CONSTRAINT chk_so_paymode CHECK (payment_mode IN ('CASH','BANK','CREDIT'));
ALTER TABLE sales_order ADD COLUMN cash_account VARCHAR(20) REFERENCES account(code);
