-- A shop has several phone numbers on its card; 30 characters held only two of them.
ALTER TABLE shop ALTER COLUMN mobile TYPE VARCHAR(120);
ALTER TABLE shop ADD COLUMN email   VARCHAR(120);
ALTER TABLE shop ADD COLUMN website VARCHAR(120);
