-- Run as a MySQL administrator. Replace both password placeholders first.
CREATE DATABASE IF NOT EXISTS flash_inventory CHARACTER SET utf8mb4;
CREATE DATABASE IF NOT EXISTS flash_orders CHARACTER SET utf8mb4;

CREATE USER IF NOT EXISTS 'flash_inventory'@'127.0.0.1' IDENTIFIED BY 'YOUR_INVENTORY_DB_PASSWORD';
CREATE USER IF NOT EXISTS 'flash_orders'@'127.0.0.1' IDENTIFIED BY 'YOUR_ORDER_DB_PASSWORD';

GRANT SELECT, INSERT, UPDATE, CREATE, REFERENCES ON flash_inventory.* TO 'flash_inventory'@'127.0.0.1';
GRANT SELECT, INSERT, UPDATE, CREATE, REFERENCES ON flash_orders.* TO 'flash_orders'@'127.0.0.1';
