-- Transport and lifting are typed separately on a sale. transport_and_lifting stays the total (journals, balances and
-- reports use it); lifting is the part of it that is lifting. NULL = an older sale where the two were typed as one amount.
ALTER TABLE sales_order ADD COLUMN lifting NUMERIC(14,2);
ALTER TABLE sales_order ADD CONSTRAINT sales_order_lifting_part CHECK (lifting >= 0 AND lifting <= transport_and_lifting);
