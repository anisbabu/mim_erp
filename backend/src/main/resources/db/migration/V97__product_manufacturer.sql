-- Manufacturer of a hardware product (free text, optional). Boards leave it empty.
ALTER TABLE product ADD COLUMN manufacturer VARCHAR(100);
