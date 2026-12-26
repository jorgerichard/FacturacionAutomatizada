-- Customer Service owns customer_db.customers. No cross-service FK and no inferred legacy associations.
ALTER TABLE quotation_entity ADD COLUMN customer_id BIGINT NULL, ADD INDEX idx_quotation_customer_id (customer_id);
