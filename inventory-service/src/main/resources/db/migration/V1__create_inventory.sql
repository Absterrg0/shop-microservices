CREATE TABLE inventory_items (
    product_id BIGINT      PRIMARY KEY,
    available  INTEGER     NOT NULL CHECK (available >= 0),
    reserved   INTEGER     NOT NULL DEFAULT 0 CHECK (reserved >= 0),
    version    BIGINT      NOT NULL DEFAULT 0,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE reservations (
    order_id   UUID        PRIMARY KEY,
    status     VARCHAR(20) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE reservation_lines (
    order_id   UUID    NOT NULL REFERENCES reservations (order_id) ON DELETE CASCADE,
    product_id BIGINT  NOT NULL,
    quantity   INTEGER NOT NULL CHECK (quantity > 0)
);

CREATE INDEX idx_reservation_lines_order ON reservation_lines (order_id);

-- Demo stock for the products product-service seeds (ids 1-5).
INSERT INTO inventory_items (product_id, available) VALUES
    (1, 50),
    (2, 120),
    (3, 15),
    (4, 40),
    (5, 500);
