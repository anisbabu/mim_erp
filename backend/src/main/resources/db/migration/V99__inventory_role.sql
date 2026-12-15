-- Inventory role: the Inventory app (stock, adjustments, price variance, stock reports), company-wide, no shop binding.
ALTER TABLE app_user DROP CONSTRAINT chk_user_role;
ALTER TABLE app_user ADD CONSTRAINT chk_user_role CHECK (role IN ('SALESPERSON','MANAGER','ACCOUNTANT','ADMIN','INVENTORY'));
