-- New document numbers: PI#, SI#, CN# (challan), TN#, RV#, PV#, CV#, PCV#, ADJ#, without the year.
-- Numbers already given stay as they are; each count carries on from the last one.

-- Receipt and contra vouchers: one gapless counter for all years (yr = 0), as V102 did for JE and PV.
INSERT INTO doc_counter (prefix, yr, last_no)
SELECT prefix, 0, MAX(last_no) FROM doc_counter WHERE prefix IN ('RV', 'CV') GROUP BY prefix
ON CONFLICT (prefix, yr) DO NOTHING;

-- Purchase orders and direct purchases are both PI#, so they share one sequence, starting after the highest of either.
CREATE SEQUENCE IF NOT EXISTS seq_pi;
SELECT setval('seq_pi', GREATEST(1, m.n), m.n > 0)
FROM (SELECT COALESCE(MAX(substring(po_no FROM '^(?:PO|DP)-\d{4}-(\d{1,9})$')::bigint), 0) AS n FROM purchase_order) m;
