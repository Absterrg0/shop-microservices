-- Demo catalog. inventory-service seeds stock for the same ids (1-5).
INSERT INTO products (id, sku, name, description, price) VALUES
    (1, 'KB-MECH-001', 'Mechanical Keyboard', 'Tenkeyless, hot-swappable switches', 89.99),
    (2, 'MS-WL-002', 'Wireless Mouse', 'Ergonomic, 2.4 GHz and Bluetooth', 39.50),
    (3, 'MN-27-003', '27" Monitor', '1440p IPS, 144 Hz', 279.00),
    (4, 'HS-USB-004', 'USB Headset', 'Closed-back with noise-cancelling mic', 59.00),
    (5, 'CB-USBC-005', 'USB-C Cable', '2 m, 100 W', 12.99);

-- New products get ids above the seeded range.
ALTER TABLE products ALTER COLUMN id RESTART WITH 1000;
