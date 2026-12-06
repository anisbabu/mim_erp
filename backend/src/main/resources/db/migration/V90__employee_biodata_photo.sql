-- =====================================================================
-- V90 — Employee bio-data fields (parents, religion, nationality, height,
-- education, experience) and a photo, stored as a base64 data URL — no
-- file-storage infra exists yet in this app, and ID photos are small.
-- =====================================================================

ALTER TABLE employee
    ADD COLUMN father_name              VARCHAR(160),
    ADD COLUMN mother_name              VARCHAR(160),
    ADD COLUMN religion                 VARCHAR(60),
    ADD COLUMN nationality              VARCHAR(60),
    ADD COLUMN height                   VARCHAR(20),
    ADD COLUMN educational_qualification VARCHAR(200),
    ADD COLUMN job_experience           TEXT,
    ADD COLUMN photo                    TEXT;
