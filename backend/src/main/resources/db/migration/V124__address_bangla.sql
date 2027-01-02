-- Address in Bangla: written by the form from the English one, printed on every invoice, challan and token.
ALTER TABLE customer    ADD COLUMN address_bn          varchar(400);
ALTER TABLE sales_order ADD COLUMN delivery_address_bn varchar(400);
