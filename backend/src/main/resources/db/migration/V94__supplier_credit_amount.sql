-- How much the supplier allows us to owe (goods on credit). Blank = not agreed / not known.
ALTER TABLE supplier ADD COLUMN credit_amount NUMERIC(16,2) CHECK (credit_amount >= 0);
