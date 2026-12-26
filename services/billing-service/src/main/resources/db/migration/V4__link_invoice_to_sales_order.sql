ALTER TABLE billing_invoices
    ADD COLUMN sale_order_id BIGINT NULL,
    ADD CONSTRAINT uk_billing_invoice_sale_order UNIQUE (sale_order_id);
