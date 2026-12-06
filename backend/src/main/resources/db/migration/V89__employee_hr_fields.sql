-- =====================================================================
-- V89 — Employee: HR personal-info fields, and a trimmed salary profile
-- (basic + daily conveyance/tiffin + marketing-only transport allowance).
-- =====================================================================

ALTER TABLE employee
    ADD COLUMN nid                VARCHAR(40),
    ADD COLUMN dob                DATE,
    ADD COLUMN blood_group        VARCHAR(10),
    ADD COLUMN emergency_contact  VARCHAR(30),
    ADD COLUMN present_address    VARCHAR(255),
    ADD COLUMN permanent_address  VARCHAR(255),
    ADD COLUMN exit_date          DATE,
    ADD COLUMN daily_conveyance   NUMERIC(16,2) NOT NULL DEFAULT 0;

UPDATE employee SET present_address = address;

ALTER TABLE employee
    DROP COLUMN address,
    DROP COLUMN salary_type,
    DROP COLUMN house_rent,
    DROP COLUMN medical,
    DROP COLUMN other_allowance,
    DROP COLUMN overtime_rate;
