-- The company's list price, for reference next to the selling price band. It is not used to check a sale.
ALTER TABLE product ADD COLUMN list_price NUMERIC(16,2) CHECK (list_price >= 0);
