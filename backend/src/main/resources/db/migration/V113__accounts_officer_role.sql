-- Accounts Officer: keys in other people's sales from handwritten invoices. Sales app, inventory, sales register
-- and sales ledger; bound to one or more shops like a manager.
ALTER TABLE app_user DROP CONSTRAINT chk_user_role;
ALTER TABLE app_user ADD CONSTRAINT chk_user_role CHECK (role IN ('SALESPERSON','MANAGER','ACCOUNTANT','ADMIN','INVENTORY','ACCOUNTS_OFFICER'));
