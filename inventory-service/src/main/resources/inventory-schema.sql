CREATE TABLE IF NOT EXISTS stock (
    sku VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
    total INT NOT NULL,
    available INT NOT NULL,
    reserved INT NOT NULL DEFAULT 0,
    sold INT NOT NULL DEFAULT 0,
    CHECK (available >= 0 AND reserved >= 0 AND sold >= 0 AND total = available + reserved + sold)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS reservations (
    order_id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
    sku VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    quantity INT NOT NULL CHECK (quantity > 0),
    status VARCHAR(24) NOT NULL,
    expires_at TIMESTAMP(6),
    INDEX reservation_expiry (status, expires_at, order_id)
) ENGINE=InnoDB;
