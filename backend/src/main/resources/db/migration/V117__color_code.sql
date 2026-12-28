-- The maker's colour number of a board (2001 of an acrylic sheet), picked beside the colour in the product form.

CREATE TABLE color_code (
    id         UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    name       VARCHAR(40) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX uq_color_code_name ON color_code (upper(name));

INSERT INTO color_code (name) VALUES
    ('2001'), ('2002'), ('2003'), ('2004'), ('2005'), ('2006'), ('2007'), ('2008'), ('2009'), ('2010'),
    ('2011'), ('2012'), ('2013'), ('2014'), ('2015'), ('2016'), ('2017'), ('2018'), ('2019'), ('2020'),
    ('2021'), ('2023'), ('2026'), ('2027'), ('2028'), ('2029'), ('2031'), ('2032'), ('2033');

ALTER TABLE product ADD COLUMN color_code VARCHAR(40);
