-- Historical quotations retain their original unverified amount and have NULL snapshot columns.
ALTER TABLE quotation_entity
  ADD COLUMN product_id BIGINT NULL,
  ADD COLUMN product_sku VARCHAR(255) NULL,
  ADD COLUMN unit_price DECIMAL(19,4) NULL,
  ADD COLUMN quoted_total DECIMAL(19,4) NULL,
  ADD CONSTRAINT fk_quotation_product FOREIGN KEY (product_id) REFERENCES product_entity(id);
