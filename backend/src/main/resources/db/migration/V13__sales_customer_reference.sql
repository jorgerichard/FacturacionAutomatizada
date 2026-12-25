-- The immutable registered buyer differs from the later invoice reservation used by legacy orders.
ALTER TABLE sales_order_entity ADD COLUMN customer_id BIGINT NULL, ADD INDEX idx_sales_customer_id (customer_id);
