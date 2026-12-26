ALTER TABLE retailers
    ADD COLUMN owner_admin_id BIGINT REFERENCES users(id) ON DELETE RESTRICT;

ALTER TABLE products
    ADD COLUMN owner_admin_id BIGINT REFERENCES users(id) ON DELETE RESTRICT;

ALTER TABLE product_categories
    ADD COLUMN owner_admin_id BIGINT REFERENCES users(id) ON DELETE RESTRICT;

UPDATE retailers
SET owner_admin_id = (
    SELECT admin.id
    FROM users admin
    JOIN roles admin_role ON admin_role.id = admin.role_id AND admin_role.code = 'ADMIN'
    ORDER BY admin.id
    LIMIT 1
)
WHERE owner_admin_id IS NULL;

UPDATE products
SET owner_admin_id = (
    SELECT admin.id
    FROM users admin
    JOIN roles admin_role ON admin_role.id = admin.role_id AND admin_role.code = 'ADMIN'
    ORDER BY admin.id
    LIMIT 1
)
WHERE owner_admin_id IS NULL;

UPDATE product_categories
SET owner_admin_id = (
    SELECT admin.id
    FROM users admin
    JOIN roles admin_role ON admin_role.id = admin.role_id AND admin_role.code = 'ADMIN'
    ORDER BY admin.id
    LIMIT 1
)
WHERE owner_admin_id IS NULL;

ALTER TABLE retailers
    ADD CONSTRAINT ck_retailers_owner_admin_required
    CHECK (owner_admin_id IS NOT NULL) NOT VALID;

ALTER TABLE products
    ADD CONSTRAINT ck_products_owner_admin_required
    CHECK (owner_admin_id IS NOT NULL) NOT VALID;

ALTER TABLE product_categories
    ADD CONSTRAINT ck_product_categories_owner_admin_required
    CHECK (owner_admin_id IS NOT NULL) NOT VALID;

ALTER TABLE product_categories
    DROP CONSTRAINT uq_category_name_parent;

ALTER TABLE product_categories
    ADD CONSTRAINT uq_product_categories_id_owner UNIQUE (id, owner_admin_id);

ALTER TABLE product_categories
    ADD CONSTRAINT fk_product_categories_parent_tenant
    FOREIGN KEY (parent_id, owner_admin_id)
    REFERENCES product_categories (id, owner_admin_id);

CREATE INDEX idx_product_categories_root_name_tenant
    ON product_categories(owner_admin_id, name)
    WHERE parent_id IS NULL;

CREATE UNIQUE INDEX uq_product_categories_child_name_tenant
    ON product_categories(owner_admin_id, parent_id, name)
    WHERE parent_id IS NOT NULL;

ALTER TABLE products
    ADD CONSTRAINT fk_products_category_tenant
    FOREIGN KEY (category_id, owner_admin_id)
    REFERENCES product_categories (id, owner_admin_id);

CREATE INDEX idx_retailers_owner_name
    ON retailers(owner_admin_id, business_name);

CREATE INDEX idx_products_owner_name
    ON products(owner_admin_id, product_name);

CREATE INDEX idx_product_categories_owner_order
    ON product_categories(owner_admin_id, display_order, name);

CREATE OR REPLACE FUNCTION validate_order_item_tenant()
RETURNS TRIGGER
LANGUAGE plpgsql
AS $$
BEGIN
    IF NEW.product_id IS NOT NULL AND NOT EXISTS (
        SELECT 1
        FROM orders order_record
        JOIN retailers retailer ON retailer.id = order_record.retailer_id
        JOIN products product
          ON product.id = NEW.product_id
         AND product.owner_admin_id = retailer.owner_admin_id
        WHERE order_record.id = NEW.order_id
    ) THEN
        RAISE EXCEPTION 'Order product does not belong to the retailer tenant';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER trg_validate_order_item_tenant
BEFORE INSERT OR UPDATE OF order_id, product_id ON order_items
FOR EACH ROW EXECUTE FUNCTION validate_order_item_tenant();

DELETE FROM notifications notification
USING users recipient, orders order_record, retailers retailer
WHERE notification.event_type = 'NEW_ORDER'
  AND recipient.id = notification.recipient_user_id
  AND order_record.id::text = (notification.data ->> 'orderId')
  AND retailer.id = order_record.retailer_id
  AND retailer.owner_admin_id IS DISTINCT FROM recipient.id;

DELETE FROM notifications notification
USING users recipient, retailers retailer, products product
WHERE notification.event_type = 'PRODUCT_PRICE_UPDATED'
  AND recipient.id = notification.recipient_user_id
  AND retailer.id = recipient.retailer_id
  AND product.id::text = (notification.data ->> 'productId')
  AND retailer.owner_admin_id IS DISTINCT FROM product.owner_admin_id;

DELETE FROM notifications notification
USING users recipient, retailers retailer, announcements announcement
WHERE notification.event_type = 'ANNOUNCEMENT'
  AND recipient.id = notification.recipient_user_id
  AND retailer.id = recipient.retailer_id
  AND announcement.id::text = (notification.data ->> 'announcementId')
  AND announcement.created_by IS DISTINCT FROM retailer.owner_admin_id;
