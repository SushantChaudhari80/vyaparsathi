ALTER TABLE orders
    ADD COLUMN placed_by_user_id BIGINT REFERENCES users(id) ON DELETE SET NULL;

CREATE INDEX idx_orders_placed_by_user
    ON orders(placed_by_user_id)
    WHERE placed_by_user_id IS NOT NULL;
