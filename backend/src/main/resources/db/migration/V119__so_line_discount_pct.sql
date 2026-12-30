-- The % typed on a line of a Discount Sale. discount_amt stays the amount that is booked; it can also hold the
-- line's share of a Taka discount on the whole bill, so the % cannot be worked back from it.
ALTER TABLE so_line ADD COLUMN IF NOT EXISTS discount_pct numeric(9,6);
