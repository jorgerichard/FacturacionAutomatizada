-- No deletion or correction of historical rows. Resolve duplicate SKUs before applying.
CREATE UNIQUE INDEX uk_product_entity_sku ON product_entity (sku);
