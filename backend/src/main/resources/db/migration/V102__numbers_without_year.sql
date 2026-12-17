-- Journal entries and payment vouchers are numbered without the year (JE-000076, PV-000009).
-- One counter per prefix for all years (yr = 0), carrying on from the highest number used so far.
-- Numbers already given stay as they are.
INSERT INTO doc_counter (prefix, yr, last_no)
SELECT prefix, 0, MAX(last_no) FROM doc_counter WHERE prefix IN ('JE', 'PV') GROUP BY prefix
ON CONFLICT (prefix, yr) DO NOTHING;
