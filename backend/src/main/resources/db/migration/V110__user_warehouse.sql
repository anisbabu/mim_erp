-- The warehouse a user works in: their dashboard counts only that warehouse's tokens and stock (none = all).
CREATE TABLE user_warehouse (
    user_id      UUID NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    warehouse_id UUID NOT NULL REFERENCES warehouse(id) ON DELETE CASCADE,
    PRIMARY KEY (user_id, warehouse_id)
);
