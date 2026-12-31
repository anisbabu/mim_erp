-- Who entered the sale (may differ from its salesperson); that person may change the products on its tokens.
ALTER TABLE sales_order ADD COLUMN created_by UUID REFERENCES app_user(id);

-- older sales: take it from the activity log
UPDATE sales_order o SET created_by = a.user_id
  FROM audit_log a
  JOIN app_user u ON u.id = a.user_id
 WHERE a.table_name = 'sales_order' AND a.action = 'create' AND a.record_id = o.id::text;
