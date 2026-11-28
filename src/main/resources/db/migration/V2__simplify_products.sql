DROP INDEX IF EXISTS idx_products_category_active;
DROP INDEX IF EXISTS idx_products_metadata;
DROP INDEX IF EXISTS idx_product_images_product;
DROP INDEX IF EXISTS uq_product_one_primary_image;

ALTER TABLE products DROP COLUMN IF EXISTS sku;
ALTER TABLE products DROP COLUMN IF EXISTS mrp;
ALTER TABLE products DROP COLUMN IF EXISTS tax_rate;
ALTER TABLE products DROP COLUMN IF EXISTS min_order_quantity;
ALTER TABLE products DROP COLUMN IF EXISTS quantity_step;
ALTER TABLE products DROP COLUMN IF EXISTS metadata;
ALTER TABLE products DROP COLUMN IF EXISTS is_active;
ALTER TABLE products DROP COLUMN IF EXISTS deleted_at;
ALTER TABLE products DROP COLUMN IF EXISTS display_order;

DROP TABLE IF EXISTS product_images CASCADE;

ALTER TABLE products ADD COLUMN IF NOT EXISTS image_data BYTEA;

CREATE INDEX IF NOT EXISTS idx_products_category ON products(category_id);
