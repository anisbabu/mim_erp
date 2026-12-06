-- Master/Detail line grouping on Sales Order: a Master row (e.g. "Board + HPL") groups several
-- real Detail product lines; group_no ties them together within one order. Null = standalone line,
-- i.e. today's behavior, unchanged for every existing order/challan.
ALTER TABLE product  ADD COLUMN is_service BOOLEAN NOT NULL DEFAULT false;

ALTER TABLE so_line   ADD COLUMN group_no INTEGER;
ALTER TABLE so_line   ADD COLUMN group_name VARCHAR(255);
ALTER TABLE so_line   ADD COLUMN group_name_bn VARCHAR(255);
ALTER TABLE so_line   ADD COLUMN group_qty NUMERIC(16,2);

ALTER TABLE dc_line   ADD COLUMN group_no INTEGER;
ALTER TABLE dc_line   ADD COLUMN group_name VARCHAR(255);
ALTER TABLE dc_line   ADD COLUMN group_name_bn VARCHAR(255);
ALTER TABLE dc_line   ADD COLUMN group_qty NUMERIC(16,2);

-- A Service line (e.g. Pasting/lamination labor) has no FIFO stock layer to point to.
ALTER TABLE dc_line   ALTER COLUMN stock_layer_id DROP NOT NULL;
