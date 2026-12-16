-- Master names are kept in capitals (suppliers and warehouses already were; the API now does the same on save).
-- Bangla names have no capitals and are untouched; employees and user names stay as typed.
UPDATE product  SET name = upper(trim(name)), full_name = upper(trim(full_name))
 WHERE name IS DISTINCT FROM upper(trim(name)) OR full_name IS DISTINCT FROM upper(trim(full_name));
UPDATE customer SET name = upper(trim(name)) WHERE name <> upper(trim(name));
UPDATE supplier SET name = upper(trim(name)) WHERE name <> upper(trim(name));
UPDATE shop      SET name = upper(trim(name)) WHERE name <> upper(trim(name));
UPDATE warehouse SET name = upper(trim(name)) WHERE name <> upper(trim(name));
UPDATE account   SET name = upper(trim(name)) WHERE party_type IS NOT NULL AND name <> upper(trim(name));
