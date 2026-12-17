CREATE TABLE billing_payment_receipt_outbox (
    invoice_id BIGINT NOT NULL PRIMARY KEY,
    invoice_number VARCHAR(255) NOT NULL,
    customer_id BIGINT NOT NULL,
    customer_name VARCHAR(255) NOT NULL,
    total DOUBLE NOT NULL,
    confirmed_at TIMESTAMP(6) NOT NULL,
    published_at TIMESTAMP(6) NULL,
    INDEX idx_payment_receipt_unpublished (published_at, invoice_id)
) ENGINE=InnoDB;
