ALTER TABLE so_line ADD COLUMN dc_id UUID REFERENCES delivery_challan(id);
