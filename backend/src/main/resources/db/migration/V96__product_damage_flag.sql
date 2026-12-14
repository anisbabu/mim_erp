-- Damage flag on products. A product with DAMAGE in its name is always flagged (one old name is
-- spelled DAMAG); Product.flagDamageByName applies the same rule on every save.

ALTER TABLE product ADD COLUMN is_damage BOOLEAN NOT NULL DEFAULT FALSE;

UPDATE product SET is_damage = TRUE WHERE name ~* '\mDAMAG';
