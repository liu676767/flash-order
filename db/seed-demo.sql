-- Run after the inventory service has created its tables.
INSERT INTO flash_inventory.stock (sku, total, available)
VALUES ('demo-sku', 5, 5), ('benchmark-100', 100, 100)
ON DUPLICATE KEY UPDATE sku = sku;
