-- Imported customer and supplier ledgers have no Bangla name: take it from the customer / supplier.
-- New ones already get it from LedgerService.
UPDATE account a SET name_bn = c.name_bn
FROM customer c
WHERE a.party_type = 'CUSTOMER' AND a.party_id = c.id
  AND coalesce(trim(a.name_bn), '') = '' AND coalesce(trim(c.name_bn), '') <> '';

UPDATE account a SET name_bn = s.name_bn
FROM supplier s
WHERE a.party_type = 'SUPPLIER' AND a.party_id = s.id
  AND coalesce(trim(a.name_bn), '') = '' AND coalesce(trim(s.name_bn), '') <> '';
