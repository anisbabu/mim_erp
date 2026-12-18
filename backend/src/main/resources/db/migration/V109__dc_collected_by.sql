-- who confirmed the pickup at the warehouse gate (staff login, INVENTORY role); null on pickups confirmed before this
ALTER TABLE delivery_challan ADD COLUMN collected_by UUID REFERENCES app_user(id);
