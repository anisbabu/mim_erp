-- Market Bill sales: the customer is the salesperson's Market Bill ledger; client_name is who actually bought.
ALTER TABLE sales_order ADD COLUMN client_name VARCHAR(200);
