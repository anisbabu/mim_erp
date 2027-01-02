-- A service (e.g. Pasting) leaves no warehouse: a challan with nothing but services has none.
ALTER TABLE delivery_challan ALTER COLUMN warehouse_id DROP NOT NULL;
