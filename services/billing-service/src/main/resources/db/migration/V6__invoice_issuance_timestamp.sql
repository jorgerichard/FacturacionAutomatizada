-- Preserve unknown historical dates. No timestamp is inferred from due_date or the sequence.
ALTER TABLE billing_invoices ADD COLUMN issued_at DATETIME(6) NULL;
CREATE INDEX idx_invoice_issued_customer ON billing_invoices (issued_at, customer_id, id);
