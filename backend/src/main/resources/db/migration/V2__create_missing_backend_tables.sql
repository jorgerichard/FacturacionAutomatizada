CREATE TABLE IF NOT EXISTS app_user (
    id BIGINT NOT NULL AUTO_INCREMENT,
    username VARCHAR(255) NOT NULL,
    password VARCHAR(255) NOT NULL,
    roles VARCHAR(255) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_app_user_username (username)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS customer_entity (
    id BIGINT NOT NULL AUTO_INCREMENT,
    email VARCHAR(255),
    name VARCHAR(255),
    rut VARCHAR(255),
    PRIMARY KEY (id)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS inventory_item_entity (
    id BIGINT NOT NULL AUTO_INCREMENT,
    name VARCHAR(255),
    price DOUBLE,
    sku VARCHAR(255),
    stock INT,
    PRIMARY KEY (id)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS invoice_entity (
    id BIGINT NOT NULL AUTO_INCREMENT,
    customer_name VARCHAR(255),
    due_date VARCHAR(255),
    number VARCHAR(255),
    payment_status VARCHAR(255),
    status VARCHAR(255),
    total DOUBLE,
    PRIMARY KEY (id)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS product_entity (
    id BIGINT NOT NULL AUTO_INCREMENT,
    name VARCHAR(255),
    price DOUBLE,
    sku VARCHAR(255),
    PRIMARY KEY (id)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS quotation_entity (
    id BIGINT NOT NULL AUTO_INCREMENT,
    customer_name VARCHAR(255),
    product_name VARCHAR(255),
    quantity INT,
    total DOUBLE,
    PRIMARY KEY (id)
) ENGINE=InnoDB;
