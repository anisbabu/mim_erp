-- Contact details from the old software's customer list. mobile stays the one main number
-- (WhatsApp, receipts); other_phones holds any further numbers, comma separated.
ALTER TABLE customer
    ADD COLUMN other_phones   VARCHAR(160),
    ADD COLUMN fax            VARCHAR(60),
    ADD COLUMN email          VARCHAR(160),
    ADD COLUMN contact_person VARCHAR(160);
