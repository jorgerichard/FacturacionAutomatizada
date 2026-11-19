CREATE TABLE receipt_entity (
    id VARCHAR(36) NOT NULL,
    invoice_id VARCHAR(255),
    customer_id VARCHAR(255),
    customer_name VARCHAR(255),
    amount DOUBLE NOT NULL,
    currency VARCHAR(255),
    status VARCHAR(255),
    notes VARCHAR(255),
    created_at TIMESTAMP(6),
    updated_at TIMESTAMP(6),
    PRIMARY KEY (id),
    INDEX idx_receipt_invoice_id (invoice_id),
    INDEX idx_receipt_customer_id (customer_id)
) ENGINE=InnoDB;
