-- Independent migration: no deletion or automatic merger of historical stock.
CREATE UNIQUE INDEX uk_inventory_item_sku ON inventory_item_entity (sku);
