-- Brand list for the product form. product.supplier_tag holds the brand name (shown as "Brand").

CREATE TABLE brand (
    id         UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    name       VARCHAR(100) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX uq_brand_name ON brand (upper(name));

INSERT INTO brand (name) VALUES
    ('A-CLASS'), ('A.R'), ('AB'), ('ABC'), ('ABMER'), ('AC'), ('ADHORA'), ('ADVANCE'),
    ('AHMED'), ('AICA'), ('AIROLAM'), ('AKIJ'), ('AL MICO'), ('AL MONSUR'), ('AL-AMIN'), ('AL-MONSUR'),
    ('ALBION'), ('ALIF HI-TECH'), ('ALMICO'), ('ALPHA'), ('ALVION 22'), ('AMBER'), ('AMERICANO'), ('ANAM'),
    ('ARCHETIVE AIROLAM'), ('AROMA'), ('AROMEX'), ('ARS 7G'), ('ASHIK'), ('ASHIQ'), ('AZAD-APM'), ('BCL'),
    ('BEAUTY'), ('BELADOR'), ('BENGAL'), ('BENGAL-EXTREME'), ('BENGAL-EXTRIM'), ('BENGAL-JOTY'), ('BENGLE-EXTRIM'), ('BG F'),
    ('BG'), ('BHAI BHAI'), ('BIG'), ('BIR'), ('BISMILLAH'), ('BLACK'), ('BLUE PRINT'), ('BLUEPRINT'),
    ('BOOMERANG'), ('BOSS'), ('CAMEL SHEET'), ('CAMEL ZINC'), ('CAMEL'), ('CF'), ('CH'), ('CHAINA'),
    ('CHINA'), ('CITY'), ('CLAM'), ('COCA COLA WHITE'), ('COPPER'), ('CP'), ('CRYSAL'), ('CRYSTAL'),
    ('D024'), ('D031'), ('DASHI'), ('DECOR'), ('DECORAMA'), ('DESH LINK'), ('DESHI'), ('DESIGN STUDIO'),
    ('DHAKA PLY'), ('DING QI - 68002'), ('DORMAX'), ('DTCR'), ('E-TOUCH'), ('EASY AC'), ('EASY SS'), ('EASY'),
    ('ECONO'), ('ELEPHANT'), ('EMA'), ('ETAH'), ('EXTREM-BENGAL'), ('F I INT.-GREEN TOUCH'), ('F'), ('FAST'),
    ('FCS'), ('FERVENT'), ('FEVECOL'), ('FEVICOL'), ('FIXWAY'), ('FORTUN'), ('FULL'), ('FUTLIS'),
    ('GB'), ('GLOP'), ('GODREJ'), ('GOLDEN TATA'), ('GOLDEN'), ('GOOD WALL'), ('GOOD WELL'), ('GOODEL'),
    ('GOODLE'), ('GREEN BOARD'), ('GREEN LAM'), ('GREEN TOUCH'), ('GREY'), ('GULLI'), ('H'), ('HAFELE'),
    ('HAFFEL'), ('HARN'), ('HB'), ('HBL'), ('HEAVY H HI-CLASS'), ('HI-CARE'), ('HI-CLASS'), ('HI-TECH'),
    ('HP'), ('ICARDI'), ('IMPORT'), ('INDIAN'), ('IRANZO'), ('J.M'), ('JB'), ('JEROX'),
    ('JK'), ('JM'), ('JMT'), ('JOTY'), ('JUTI'), ('KATA 1/2'), ('KING'), ('KS'),
    ('LIRA'), ('LONG'), ('LUXURY'), ('M'), ('MAL'), ('MAMUN BUILDERS'), ('MARS'), ('MARTIN'),
    ('MASTER'), ('MAT SUMPIN'), ('MATEX'), ('MATT'), ('MAX- MART'), ('MAX-MART'), ('MAXMART'), ('MAXTMART'),
    ('MAYA'), ('MB'), ('MEDIUM'), ('MEGGO/AL-MONSUR'), ('MEGHNA'), ('MERINO'), ('MIM'), ('MINDY'),
    ('MIRAZ'), ('MOBAJ'), ('MOBAZ'), ('MODERN'), ('MODREN'), ('MONIR'), ('MORAJ'), ('MORIOM'),
    ('MRS'), ('MS'), ('N POLY'), ('NATURAL'), ('NATURE'), ('NEW MIKA'), ('NHL'), ('NORMAL P HI-CLASS'),
    ('NP'), ('OPEN SOURCE'), ('ORIENTAL'), ('PESTING'), ('PK138-22 MIKADO'), ('POLY'), ('PORTX'), ('PRESTIGIO'),
    ('PRIME'), ('PRIMIUM'), ('PROKOSH'), ('PROTEX'), ('PVC'), ('RAHMAN'), ('RAIDER'), ('RAINBOW'),
    ('RB F'), ('RB'), ('RE'), ('REAL PLY'), ('REAL'), ('REBECCA'), ('REMAC SUPPER'), ('RFL'),
    ('RFQ BEST'), ('RG'), ('RIS-BOSS'), ('RK'), ('ROLAND'), ('RONY GOLD'), ('RONY'), ('SAIFUL'),
    ('SAMRAT'), ('SES'), ('SHAMPAIN'), ('SHELTECH'), ('SHORT'), ('SILVER'), ('SK138-22 MIKADO'), ('SK138-22C MIKADO'),
    ('SK138-32 MIKADO'), ('SK6139-22 MIKADO'), ('SKY DECOR'), ('SLIVER'), ('SMART ECO'), ('SMART'), ('SMB'), ('SMOLL'),
    ('SNS'), ('SOLIT'), ('SOLUTION'), ('SRM'), ('SS'), ('STAR PARTEX'), ('STAR PIPE'), ('STAR'),
    ('STAR- PIPE'), ('STAR-PARTEX'), ('STAR-PIPE'), ('STARE PARTEX'), ('STER PARTEX'), ('STI'), ('STORYLAM'), ('SUMPIN'),
    ('SUNDARBON'), ('SUPER'), ('T BLACK'), ('T DEEP CP'), ('T GOLDEN'), ('T SHAMPAIN'), ('T SILVER'), ('T.I.T'),
    ('T.P.P'), ('TERRATOUCH'), ('TOP CARE'), ('TRI-T'), ('TRUSTY'), ('U HEAVY BLACK'), ('U HEAVY DEEP CP'), ('U HEAVY GOLDEN'),
    ('U HEAVY SHAMPAIN'), ('U HEAVY SILVER'), ('U LIGHT BLACK'), ('U LIGHT GOLDEN'), ('U LIGHT SHAMPAIN'), ('U LIGHT SILVER'), ('UNIQUE'), ('UNITED'),
    ('V. LAB'), ('V.LAB'), ('VENEER HOUSE'), ('VENEER LAB'), ('VIRA'), ('WELLOO'), ('WELLOO- SDB 88065'), ('WHITE'),
    ('WOOD GENESIS'), ('WOOD LAND'), ('WOOD WORLD'), ('WOODLAND'), ('WOODTECH'), ('YELLOW'), ('YEXIN-PH2'), ('YJX'),
    ('YPN'), ('10G'), ('10MM'), ('138-22 AL-MONSUR'), ('138-22 TENGSHAO'), ('138-22AC MIKADO'), ('19MM'), ('20GM'),
    ('35MM'), ('5MM SS'), ('60MM'), ('6MM'), ('80T'), ('8M');

-- brands already used on products but missing from the list above
INSERT INTO brand (name)
SELECT DISTINCT upper(trim(supplier_tag)) FROM product
WHERE trim(supplier_tag) <> ''
ON CONFLICT DO NOTHING;
