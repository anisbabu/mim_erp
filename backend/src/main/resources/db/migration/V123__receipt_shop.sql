-- the shop that took a customer's money, so the receipt is in that shop's cash book; empty on receipts made before this
ALTER TABLE payment ADD COLUMN shop_id UUID REFERENCES shop(id);
