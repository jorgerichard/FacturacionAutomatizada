-- Only future confirmed sales acquire this timestamp from the successful stock transaction.
-- Historical dates remain NULL; never infer them from IDs, due dates, invoice dates or wall clock at migration.
ALTER TABLE sales_order_entity
  ADD COLUMN confirmed_at DATETIME(6) NULL,
  ADD INDEX idx_sales_confirmed_at (confirmed_at, status, customer_id);
