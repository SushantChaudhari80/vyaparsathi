package in.vyaparsetu.backend.catalog;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import in.vyaparsetu.backend.notifications.NotificationInboxStore;
import in.vyaparsetu.backend.persistence.JpaQueryExecutor;
import in.vyaparsetu.backend.security.AuthPrincipal;
import in.vyaparsetu.backend.security.TenantAccess;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Valid;
import jakarta.validation.Validator;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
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
    private final TenantAccess tenantAccess;

    public CatalogController(
            JpaQueryExecutor database,
            ObjectMapper objectMapper,
            Validator validator,
            NotificationInboxStore notificationInbox,
            TenantAccess tenantAccess) {
        this.database = database;
        this.objectMapper = objectMapper;
        this.validator = validator;
        this.notificationInbox = notificationInbox;
        this.tenantAccess = tenantAccess;
    }

    public record Category(
            @NotBlank @Size(max = 120) String name,
            @PositiveOrZero Long parentId,
            String description) {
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
    public List<Map<String, Object>> categories(
            @AuthenticationPrincipal AuthPrincipal principal) {
        List<Object[]> rows = database.query(
                """
                        SELECT id, parent_id, name, description
                        FROM product_categories
                        WHERE is_active = TRUE AND owner_admin_id = ?
                        ORDER BY display_order, name
                        """,
                tenantAccess.requireAdminId(principal));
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
    public Map<String, Long> createCategory(
            @AuthenticationPrincipal AuthPrincipal principal,
            @Valid @RequestBody Category category) {
        long adminId = tenantAccess.requireAdminId(principal);
        Long parentId = normalizeParentId(category.parentId());
        if (parentId != null) {
            Number parentCount = (Number) database.value(
                    """
                            SELECT COUNT(*)
                            FROM product_categories
                            WHERE id = ? AND owner_admin_id = ?
                            """,
                    parentId,
                    adminId);
            if (parentCount.longValue() == 0) {
                throw new IllegalArgumentException("Parent category not found");
            }
        }
        long id = database.insertAndGetId(
                """
                        INSERT INTO product_categories(
                            owner_admin_id, name, parent_id, description
                        )
                        VALUES (?, ?, ?, ?)
                        """,
                adminId,
                category.name(),
                parentId,
                category.description());
        return Map.of("id", id);
    }

    @GetMapping("/admin/categories")
    @PreAuthorize("hasRole('ADMIN')")
    public List<Map<String, Object>> adminCategories(
            @AuthenticationPrincipal AuthPrincipal principal) {
        List<Object[]> rows = database.query(
                """
                        SELECT id, parent_id, name, description, is_active
                        FROM product_categories
                        WHERE owner_admin_id = ?
                        ORDER BY display_order, name
                        """,
                tenantAccess.requireAdminId(principal));
        List<Map<String, Object>> categories = new ArrayList<>(rows.size());
        for (Object[] row : rows) {
            Map<String, Object> category = new LinkedHashMap<>();
            category.put("id", ((Number) row[0]).longValue());
            Object parentId = row[1];
            category.put("parentId", parentId == null ? 0L : ((Number) parentId).longValue());
            category.put("name", row[2]);
            category.put("description", Objects.toString(row[3], ""));
            category.put("active", row[4]);
            categories.add(category);
        }
        return categories;
    }

    @PutMapping("/admin/categories/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional
    public Map<String, String> updateCategory(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable long id,
            @Valid @RequestBody Category category) {
        long adminId = tenantAccess.requireAdminId(principal);
        requireCategoryOwned(id, adminId);
        Long parentId = normalizeParentId(category.parentId());
        if (parentId != null) {
            requireCategoryOwned(parentId, adminId);
            Number descendantCount = (Number) database.value(
                    """
                            WITH RECURSIVE descendants(id) AS (
                                SELECT id FROM product_categories
                                WHERE id = ? AND owner_admin_id = ?
                                UNION
                                SELECT child.id FROM product_categories child
                                JOIN descendants parent ON child.parent_id = parent.id
                                WHERE child.owner_admin_id = ?
                            )
                            SELECT COUNT(*) FROM descendants WHERE id = ?
                            """,
                    id,
                    adminId,
                    adminId,
                    parentId);
            if (descendantCount.longValue() > 0) {
                throw new IllegalArgumentException(
                        "Parent category cannot be this category or one of its descendants");
            }
        }
        int updated = database.execute(
                """
                        UPDATE product_categories
                        SET name = ?, parent_id = ?, description = ?,
                            updated_at = CURRENT_TIMESTAMP
                        WHERE id = ? AND owner_admin_id = ?
                        """,
                category.name(),
                        parentId,
                category.description(),
                id,
                adminId);
        if (updated == 0) {
            throw new IllegalArgumentException("Category not found");
        }
        return Map.of("message", "Category updated");
    }

    @DeleteMapping("/admin/categories/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional
    public Map<String, String> deleteCategory(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable long id) {
        long adminId = tenantAccess.requireAdminId(principal);
        requireCategoryOwned(id, adminId);
        Number productCount = (Number) database.value(
                """
                        SELECT COUNT(*) FROM products
                        WHERE category_id = ? AND owner_admin_id = ?
                        """,
                id,
                adminId);
        Number childCount = (Number) database.value(
                """
                        SELECT COUNT(*) FROM product_categories
                        WHERE parent_id = ? AND owner_admin_id = ?
                        """,
                id,
                adminId);
        if (productCount.longValue() > 0 || childCount.longValue() > 0) {
            throw new IllegalArgumentException(
                    "Category has products or subcategories and cannot be deleted");
        }
        int deleted = database.execute(
                "DELETE FROM product_categories WHERE id = ? AND owner_admin_id = ?",
                id,
                adminId);
        if (deleted == 0) {
            throw new IllegalArgumentException("Category not found");
        }
        return Map.of("message", "Category deleted");
    }

    @GetMapping("/products")
    public List<Map<String, Object>> products(
            @AuthenticationPrincipal AuthPrincipal principal,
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
                          AND p.owner_admin_id = ?
                          AND (
                              ? = ''
                              OR p.product_name ILIKE '%' || ? || '%'
                              OR COALESCE(p.brand_name, '') ILIKE '%' || ? || '%'
                          )
                        ORDER BY p.product_name
                        """,
                categoryId,
                categoryId,
                tenantAccess.requireAdminId(principal),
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
            @AuthenticationPrincipal AuthPrincipal principal,
            @RequestPart("product") String productJson,
            @RequestPart(value = "image", required = false) MultipartFile image) {
        Product product = parseAndValidateProduct(productJson);
        long adminId = tenantAccess.requireAdminId(principal);
        requireCategoryOwned(product.categoryId(), adminId);
        byte[] imageData = readImage(image);
        long id = database.insertAndGetId(
                """
                        INSERT INTO products(
                            owner_admin_id, category_id, unit_id, product_name,
                            description, brand_name, selling_price, image_data
                        )
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                        """,
                adminId,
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
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable long id,
            @RequestPart("product") String productJson,
            @RequestPart(value = "image", required = false) MultipartFile image) {
        Product product = parseAndValidateProduct(productJson);
        long adminId = tenantAccess.requireAdminId(principal);
        requireCategoryOwned(product.categoryId(), adminId);
        byte[] imageData = readImage(image);
        List<Object[]> existingProducts = database.query(
                """
                        SELECT selling_price FROM products
                        WHERE id = ? AND owner_admin_id = ?
                        FOR UPDATE
                        """,
                id,
                adminId);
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
                            WHERE id = ? AND owner_admin_id = ?
                            """,
                    product.categoryId(),
                    product.unitId(),
                    product.productName(),
                    product.description(),
                    product.brandName(),
                    product.sellingPrice(),
                    imageData,
                    id,
                    adminId);
        } else {
            updated = database.execute(
                    """
                            UPDATE products
                            SET category_id = ?, unit_id = ?, product_name = ?,
                                description = ?, brand_name = ?, selling_price = ?,
                                updated_at = CURRENT_TIMESTAMP
                            WHERE id = ? AND owner_admin_id = ?
                            """,
                    product.categoryId(),
                    product.unitId(),
                    product.productName(),
                    product.description(),
                    product.brandName(),
                    product.sellingPrice(),
                    id,
                    adminId);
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
                    product.sellingPrice().toPlainString(),
                    adminId);
        }
        return Map.of("message", "Product updated");
    }

    @DeleteMapping("/admin/products/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional
    public Map<String, String> deleteProduct(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable long id) {
        int deleted = database.execute(
                "DELETE FROM products WHERE id = ? AND owner_admin_id = ?",
                id,
                tenantAccess.requireAdminId(principal));
        if (deleted == 0) {
            throw new IllegalArgumentException("Product not found");
        }
        return Map.of("message", "Product deleted");
    }

    private void requireCategoryOwned(long categoryId, long adminId) {
        Number categoryCount = (Number) database.value(
                """
                        SELECT COUNT(*)
                        FROM product_categories
                        WHERE id = ? AND owner_admin_id = ?
                        """,
                categoryId,
                adminId);
        if (categoryCount.longValue() == 0) {
            throw new IllegalArgumentException("Category not found");
        }
    }

    private static Long normalizeParentId(Long parentId) {
        return parentId == null || parentId == 0 ? null : parentId;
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
