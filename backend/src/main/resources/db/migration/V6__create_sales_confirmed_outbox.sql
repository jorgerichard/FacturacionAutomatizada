CREATE TABLE sales_confirmed_outbox (
    event_id VARCHAR(36) NOT NULL,
    sale_id BIGINT NOT NULL,
    product_id BIGINT NOT NULL,
    quantity INT NOT NULL,
    occurred_at DATETIME(6) NOT NULL,
    sent_at DATETIME(6) NULL,
    PRIMARY KEY (event_id),
    UNIQUE KEY uk_sales_confirmed_outbox_sale (sale_id),
    KEY ix_sales_confirmed_outbox_pending (sent_at, occurred_at, event_id)
) ENGINE=InnoDB;
