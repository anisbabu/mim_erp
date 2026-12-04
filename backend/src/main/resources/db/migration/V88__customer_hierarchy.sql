-- Group / Sister Concern / Site hierarchy: a customer can nest under a parent customer. The root
-- (parent_id IS NULL) holds the credit limit, credit days, and assigned salesperson, shared by
-- everything under it; descendants carry no credit fields of their own (enforced in application code).
ALTER TABLE customer ADD COLUMN parent_id UUID REFERENCES customer(id);
CREATE INDEX idx_customer_parent ON customer(parent_id);
