ALTER TABLE sales_order_entity
    ADD COLUMN cancellation_guard_enabled BIT(1) NOT NULL DEFAULT b'0',
    ADD COLUMN stock_item_id BIGINT NULL,
    ADD COLUMN invoice_reserved_customer_id BIGINT NULL,
    ADD COLUMN invoice_reserved_at DATETIME(6) NULL;

CREATE TABLE sales_order_cancellations (
    sale_id BIGINT NOT NULL,
    reason VARCHAR(255) NOT NULL,
    actor VARCHAR(255) NOT NULL,
    cancelled_at DATETIME(6) NOT NULL,
    stock_sku VARCHAR(255) NULL,
    stock_item_id BIGINT NULL,
    restored_quantity INT NOT NULL,
    PRIMARY KEY (sale_id),
    CONSTRAINT fk_sales_cancellation_order FOREIGN KEY (sale_id) REFERENCES sales_order_entity (id)
) ENGINE=InnoDB;
