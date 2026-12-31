-- Trade discount goes to the discount ledger of the sale's salesperson; without one it stays on Sales Discount (4010).
ALTER TABLE app_user ADD COLUMN discount_account_id UUID REFERENCES account(id);

-- Ledgers that hold (or once held) trade discount: reports take them off sales exactly like 4010.
-- Set when a ledger is linked to a user and never cleared, so older postings keep counting.
ALTER TABLE account ADD COLUMN trade_discount BOOLEAN NOT NULL DEFAULT false;

UPDATE app_user u SET discount_account_id = a.id
  FROM (VALUES ('arif', 'Discount (Arif)'), ('boniamin', 'Discount (Boni Amin)'), ('fahim', 'Discount (Fahim)'),
               ('faruk', 'Discount (Faruk Bhai)'), ('foraizul', 'Discount (Foraizul)'), ('forkan', 'Discount (Forkan)'),
               ('imran', 'Discount (Imran)'), ('mamun', 'Discount (Mamun)'), ('masum', 'Discount (Masum H/W)'), ('miraz', 'Discount (Meraj)'),
               ('moklasur', 'Discount (Mokles)'), ('rabbaniemon', 'Discount (Rabbani Emon)'), ('rashidul', 'Discount (Rashidul)'),
               ('ronyamin', 'Discount (Roni Amin)'), ('ruhul', 'Discount (Ruhul)'), ('sagor', 'Discount (Sagor)'),
               ('saimun', 'Discount (Saimun)'), ('sohel', 'Discount (Sohel)'), ('tuhin', 'Discount (Tuhin)'), ('ujjal', 'Discount (Ujjal)')) m(username, ledger)
  JOIN account a ON a.name = m.ledger AND a.code LIKE 'X-DSC-%'
 WHERE u.username = m.username;

UPDATE account SET trade_discount = true WHERE id IN (SELECT discount_account_id FROM app_user);
