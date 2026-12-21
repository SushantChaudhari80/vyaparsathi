package in.vyaparsetu.backend.catalog;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import in.vyaparsetu.backend.notifications.NotificationInboxStore;
import in.vyaparsetu.backend.persistence.JpaQueryExecutor;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Valid;
import jakarta.validation.Validator;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

@RestController
@RequestMapping("/api/v1")
@SecurityRequirement(name = "bearerAuth")
public class CatalogController {

    private final JpaQueryExecutor database;
    private final ObjectMapper objectMapper;
    private final Validator validator;
    private final NotificationInboxStore notificationInbox;

    public CatalogController(
            JpaQueryExecutor database,
            ObjectMapper objectMapper,
            Validator validator,
            NotificationInboxStore notificationInbox) {
        this.database = database;
        this.objectMapper = objectMapper;
        this.validator = validator;
        this.notificationInbox = notificationInbox;
    }

    public record Category(@NotBlank String name, Long parentId, String description) {
    }

    public record Product(
            @NotNull @Positive Long categoryId,
            @NotNull @Positive Long unitId,
            @NotBlank String productName,
            String description,
            String brandName,
            @NotNull @DecimalMin("0.00") BigDecimal sellingPrice) {
    }

    @GetMapping("/categories")
    public List<Map<String, Object>> categories() {
        List<Object[]> rows = database.query(
                """
                        SELECT id, parent_id, name, description
                        FROM product_categories
                        WHERE is_active = TRUE
                        ORDER BY display_order, name
                        """);
        List<Map<String, Object>> categories = new ArrayList<>(rows.size());
        for (Object[] row : rows) {
            Map<String, Object> category = new LinkedHashMap<>();
            category.put("id", ((Number) row[0]).longValue());
            Object parentId = row[1];
            category.put("parentId", parentId == null ? 0L : ((Number) parentId).longValue());
            category.put("name", row[2]);
            category.put("description", Objects.toString(row[3], ""));
            categories.add(category);
        }
        return categories;
    }

    @PostMapping("/admin/categories")
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional
    public Map<String, Long> createCategory(@Valid @RequestBody Category category) {
        long id = database.insertAndGetId(
                """
                        INSERT INTO product_categories(name, parent_id, description)
                        VALUES (?, ?, ?)
                        """,
                category.name(),
                category.parentId(),
                category.description());
        return Map.of("id", id);
    }

    @GetMapping("/products")
    public List<Map<String, Object>> products(
            @RequestParam(required = false) Long categoryId,
            @RequestParam(required = false) String search) {
        String query = search == null ? "" : search.trim();
        List<Object[]> rows = database.query(
                """
                        SELECT p.id, p.category_id, p.unit_id, p.product_name, p.description,
                               p.brand_name, p.selling_price, p.created_at, p.updated_at,
                               c.name, u.name, u.symbol, p.image_data
                        FROM products p
                        JOIN product_categories c ON c.id = p.category_id
                        JOIN units u ON u.id = p.unit_id
                        WHERE (CAST(? AS BIGINT) IS NULL OR p.category_id = ?)
                          AND (
                              ? = ''
                              OR p.product_name ILIKE '%' || ? || '%'
                              OR COALESCE(p.brand_name, '') ILIKE '%' || ? || '%'
                          )
                        ORDER BY p.product_name
                        """,
                categoryId,
                categoryId,
                query,
                query,
                query);

        List<Map<String, Object>> products = new ArrayList<>(rows.size());
        for (Object[] row : rows) {
            Map<String, Object> product = new LinkedHashMap<>();
            product.put("id", ((Number) row[0]).longValue());
            product.put("categoryId", ((Number) row[1]).longValue());
            product.put("unitId", ((Number) row[2]).longValue());
            product.put("productName", row[3]);
            product.put("description", Objects.toString(row[4], ""));
            product.put("brandName", Objects.toString(row[5], ""));
            product.put("sellingPrice", row[6]);
            product.put("createdAt", row[7]);
            product.put("updatedAt", row[8]);
            product.put("categoryName", row[9]);
            product.put("unitName", row[10]);
            product.put("unitSymbol", row[11]);
            product.put("image", row[12] == null
                    ? null
                    : Base64.getEncoder().encodeToString((byte[]) row[12]));
            products.add(product);
        }
        return products;
    }

    @PostMapping(value = "/admin/products", consumes = "multipart/form-data")
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional
    public Map<String, Object> createProduct(
            @RequestPart("product") String productJson,
            @RequestPart(value = "image", required = false) MultipartFile image) {
        Product product = parseAndValidateProduct(productJson);
        byte[] imageData = readImage(image);
        long id = database.insertAndGetId(
                """
                        INSERT INTO products(
                            category_id, unit_id, product_name, description, brand_name,
                            selling_price, image_data
                        )
                        VALUES (?, ?, ?, ?, ?, ?, ?)
                        """,
                product.categoryId(),
                product.unitId(),
                product.productName(),
                product.description(),
                product.brandName(),
                product.sellingPrice(),
                imageData);
        return Map.of("id", id, "message", "Product created");
    }

    @PutMapping(value = "/admin/products/{id}", consumes = "multipart/form-data")
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional
    public Map<String, String> updateProduct(
            @PathVariable long id,
            @RequestPart("product") String productJson,
            @RequestPart(value = "image", required = false) MultipartFile image) {
        Product product = parseAndValidateProduct(productJson);
        byte[] imageData = readImage(image);
        List<Object[]> existingProducts = database.query(
                "SELECT selling_price FROM products WHERE id = ? FOR UPDATE",
                id);
        if (existingProducts.isEmpty()) {
            throw new IllegalArgumentException("Product not found");
        }
        BigDecimal previousPrice = (BigDecimal) existingProducts.get(0)[0];

        int updated;
        if (image != null && !image.isEmpty()) {
            updated = database.execute(
                    """
                            UPDATE products
                            SET category_id = ?, unit_id = ?, product_name = ?,
                                description = ?, brand_name = ?, selling_price = ?,
                                image_data = ?, updated_at = CURRENT_TIMESTAMP
                            WHERE id = ?
                            """,
                    product.categoryId(),
                    product.unitId(),
                    product.productName(),
                    product.description(),
                    product.brandName(),
                    product.sellingPrice(),
                    imageData,
                    id);
        } else {
            updated = database.execute(
                    """
                            UPDATE products
                            SET category_id = ?, unit_id = ?, product_name = ?,
                                description = ?, brand_name = ?, selling_price = ?,
                                updated_at = CURRENT_TIMESTAMP
                            WHERE id = ?
                            """,
                    product.categoryId(),
                    product.unitId(),
                    product.productName(),
                    product.description(),
                    product.brandName(),
                    product.sellingPrice(),
                    id);
        }
        if (updated == 0) {
            throw new IllegalArgumentException("Product not found");
        }
        if (previousPrice.compareTo(product.sellingPrice()) != 0) {
            long outboxId = database.insertAndGetId(
                    """
                            INSERT INTO notification_outbox(
                                event_type, aggregate_type, aggregate_id, payload
                            )
                            VALUES (
                                'PRODUCT_PRICE_UPDATED', 'PRODUCT', ?,
                                jsonb_build_object('productName', ?, 'newPrice', ?)
                            )
                            """,
                    id,
                    product.productName(),
                    product.sellingPrice());
            notificationInbox.addProductPriceUpdate(
                    outboxId,
                    id,
                    product.productName(),
                    product.sellingPrice().toPlainString());
        }
        return Map.of("message", "Product updated");
    }

    @DeleteMapping("/admin/products/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional
    public Map<String, String> deleteProduct(@PathVariable long id) {
        int deleted = database.execute("DELETE FROM products WHERE id = ?", id);
        if (deleted == 0) {
            throw new IllegalArgumentException("Product not found");
        }
        return Map.of("message", "Product deleted");
    }

    private Product parseAndValidateProduct(String productJson) {
        Product product;
        try {
            product = objectMapper.readValue(productJson, Product.class);
        } catch (JsonProcessingException exception) {
            throw new IllegalArgumentException("The 'product' field must contain valid JSON");
        }
        Set<ConstraintViolation<Product>> violations = validator.validate(product);
        if (!violations.isEmpty()) {
            ConstraintViolation<Product> violation = violations.iterator().next();
            throw new IllegalArgumentException(
                    violation.getPropertyPath() + ": " + violation.getMessage());
        }
        return product;
    }

    private static byte[] readImage(MultipartFile image) {
        if (image == null || image.isEmpty()) {
            return null;
        }
        String contentType = image.getContentType();
        if (contentType == null || !contentType.toLowerCase(Locale.ROOT).startsWith("image/")) {
            throw new IllegalArgumentException("Image must be a valid image file");
        }
        try {
            return image.getBytes();
        } catch (IOException exception) {
            throw new IllegalArgumentException("Could not read product image");
        }
    }
}
