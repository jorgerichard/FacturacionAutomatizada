CREATE INDEX idx_payment_receipt_confirmed_at
    ON billing_payment_receipt_outbox (confirmed_at, invoice_id);
