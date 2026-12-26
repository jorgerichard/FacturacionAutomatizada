CREATE TABLE billing_invoice_sequence (
    name VARCHAR(64) NOT NULL,
    next_value BIGINT NOT NULL,
    PRIMARY KEY (name)
) ENGINE=InnoDB;

INSERT INTO billing_invoice_sequence (name, next_value)
SELECT 'invoice',
       COALESCE(MAX(CASE
           WHEN number REGEXP '^FAC-[0-9]+$'
           THEN CAST(SUBSTRING(number, 5) AS UNSIGNED)
           ELSE 0
       END), 0) + 1
FROM billing_invoices;

CREATE UNIQUE INDEX uk_billing_invoices_number ON billing_invoices (number);
