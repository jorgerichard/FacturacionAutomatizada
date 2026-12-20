CREATE TABLE sales_order_entity (
    id BIGINT NOT NULL AUTO_INCREMENT,
    customer_name VARCHAR(255) NOT NULL,
    product_id BIGINT NOT NULL,
    product_name VARCHAR(255) NOT NULL,
    product_sku VARCHAR(255) NOT NULL,
    quantity INT NOT NULL,
    unit_price DECIMAL(19,4) NOT NULL,
    total DECIMAL(19,4) NOT NULL,
    status VARCHAR(32) NOT NULL,
    PRIMARY KEY (id)
) ENGINE=InnoDB;
