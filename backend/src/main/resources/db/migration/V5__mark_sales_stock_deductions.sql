ALTER TABLE sales_order_entity
    ADD COLUMN inventory_applied BIT(1) NOT NULL DEFAULT b'0';
