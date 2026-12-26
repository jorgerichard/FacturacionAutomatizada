CREATE TABLE IF NOT EXISTS billing_invoices (
    id BIGINT NOT NULL AUTO_INCREMENT,
    customer_id BIGINT,
    customer_name VARCHAR(255),
    due_date VARCHAR(255),
    number VARCHAR(255),
    payment_status VARCHAR(255),
    status VARCHAR(255),
    total DOUBLE,
    PRIMARY KEY (id)
) ENGINE=InnoDB;
