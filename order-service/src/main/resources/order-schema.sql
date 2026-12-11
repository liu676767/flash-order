CREATE TABLE IF NOT EXISTS purchase_orders (
    order_id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
    sku VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    quantity INT NOT NULL CHECK (quantity > 0),
    status VARCHAR(24) NOT NULL,
    expires_at TIMESTAMP(6),
    next_check_at TIMESTAMP(6),
    INDEX order_recovery (next_check_at, order_id)
) ENGINE=InnoDB;
