-- Existing sales are independent of quotations. No historical association is inferred.
ALTER TABLE sales_order_entity
  ADD COLUMN quotation_id BIGINT NULL,
  ADD CONSTRAINT uk_sale_quotation UNIQUE (quotation_id),
  ADD CONSTRAINT fk_sale_quotation FOREIGN KEY (quotation_id) REFERENCES quotation_entity(id);
