package in.vyaparsetu.backend.catalog;

import in.vyaparsetu.backend.persistence.JpaQueryExecutor;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.Validator;
import jakarta.validation.ConstraintViolation;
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

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

@RestController
@RequestMapping("/api/v1")
@SecurityRequirement(name = "bearerAuth")
public class CatalogController {

    private final JpaQueryExecutor database;
    private final ProductImageStorageService imageStorage;
    private final ObjectMapper objectMapper;
    private final Validator validator;

    public CatalogController(
            JpaQueryExecutor database,
            ProductImageStorageService imageStorage,
            ObjectMapper objectMapper,
            Validator validator) {
        this.database = database;
        this.imageStorage = imageStorage;
        this.objectMapper = objectMapper;
        this.validator = validator;
    }

    public record Category(@NotBlank String name, Long parentId, String description) {
    }

    public record Product(
            @NotNull @Positive Long categoryId,
            @NotNull @Positive Long unitId,
            String sku,
            @NotBlank String productName,
            String description,
            String brandName,
            @NotNull @DecimalMin("0.00") BigDecimal sellingPrice,
            BigDecimal mrp,
            @DecimalMin("0.00") @DecimalMax("100.00") BigDecimal taxRate,
            BigDecimal minOrderQuantity,
            BigDecimal quantityStep) {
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
                        SELECT p.id, p.sku, p.product_name, p.description, p.brand_name,
                               p.selling_price, p.mrp, p.tax_rate, p.min_order_quantity,
                               p.quantity_step, p.category_id, c.name, p.unit_id, u.name, u.symbol,
                               (SELECT pi.image_url
                                FROM product_images pi
                                WHERE pi.product_id = p.id
                                ORDER BY pi.is_primary DESC, pi.display_order, pi.id
                                LIMIT 1)
                        FROM products p
                        JOIN product_categories c ON c.id = p.category_id
                        JOIN units u ON u.id = p.unit_id
                        WHERE p.is_active
                          AND p.deleted_at IS NULL
                          AND (CAST(? AS BIGINT) IS NULL OR p.category_id = ?)
                          AND (
                              ? = ''
                              OR p.product_name ILIKE '%' || ? || '%'
                              OR COALESCE(p.sku, '') ILIKE '%' || ? || '%'
                          )
                        ORDER BY p.display_order, p.product_name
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
            product.put("sku", Objects.toString(row[1], ""));
            product.put("productName", row[2]);
            product.put("description", Objects.toString(row[3], ""));
            product.put("brandName", Objects.toString(row[4], ""));
            product.put("sellingPrice", row[5]);
            product.put("mrp", row[6] == null ? BigDecimal.ZERO : row[6]);
            product.put("taxRate", row[7]);
            product.put("minOrderQuantity", row[8]);
            product.put("quantityStep", row[9]);
            product.put("categoryId", ((Number) row[10]).longValue());
            product.put("categoryName", row[11]);
            product.put("unitId", ((Number) row[12]).longValue());
            product.put("unitName", row[13]);
            product.put("unitSymbol", row[14]);
            product.put("imageUrl", Objects.toString(row[15], ""));
            products.add(product);
        }
        return products;
    }

    @PostMapping(value = "/admin/products", consumes = "multipart/form-data")
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional
    public Map<String, Object> createProductWithImage(
            @RequestPart("product") String productJson,
            @RequestPart(value = "image", required = false) MultipartFile image) {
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
        return createProductRecord(product, image);
    }

    private Map<String, Object> createProductRecord(Product product, MultipartFile image) {
        validateProductPrices(product);
        long id = database.insertAndGetId(
                """
                        INSERT INTO products(
                            category_id, unit_id, sku, product_name, description, brand_name,
                            selling_price, mrp, tax_rate, min_order_quantity, quantity_step
                        )
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """,
                product.categoryId(),
                product.unitId(),
                product.sku(),
                product.productName(),
                product.description(),
                product.brandName(),
                product.sellingPrice(),
                product.mrp(),
                defaultValue(product.taxRate(), BigDecimal.ZERO),
                defaultValue(product.minOrderQuantity(), BigDecimal.ONE),
                defaultValue(product.quantityStep(), BigDecimal.ONE));
        if (image != null && !image.isEmpty()) {
            String imageUrl = imageStorage.store(image);
            database.execute(
                    """
                            INSERT INTO product_images(product_id, image_url, alt_text, is_primary)
                            VALUES (?, ?, ?, TRUE)
                            """,
                    id,
                    imageUrl,
                    product.productName());
        }
        return Map.of("id", id, "message", "Product created");
    }

    @PutMapping("/admin/products/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional
    public Map<String, String> updateProduct(
            @PathVariable long id,
            @Valid @RequestBody Product product) {
        validateProductPrices(product);
        int updated = database.execute(
                """
                        UPDATE products
                        SET category_id = ?, unit_id = ?, sku = ?, product_name = ?,
                            description = ?, brand_name = ?, selling_price = ?, mrp = ?,
                            tax_rate = ?, min_order_quantity = ?, quantity_step = ?,
                            updated_at = CURRENT_TIMESTAMP
                        WHERE id = ? AND deleted_at IS NULL
                        """,
                product.categoryId(),
                product.unitId(),
                product.sku(),
                product.productName(),
                product.description(),
                product.brandName(),
                product.sellingPrice(),
                product.mrp(),
                defaultValue(product.taxRate(), BigDecimal.ZERO),
                defaultValue(product.minOrderQuantity(), BigDecimal.ONE),
                defaultValue(product.quantityStep(), BigDecimal.ONE),
                id);
        if (updated == 0) {
            throw new IllegalArgumentException("Product not found");
        }
        return Map.of("message", "Product updated");
    }

    @DeleteMapping("/admin/products/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional
    public Map<String, String> deleteProduct(@PathVariable long id) {
        int updated = database.execute(
                """
                        UPDATE products
                        SET is_active = FALSE, deleted_at = CURRENT_TIMESTAMP
                        WHERE id = ? AND deleted_at IS NULL
                        """,
                id);
        if (updated == 0) {
            throw new IllegalArgumentException("Product not found");
        }
        return Map.of("message", "Product deactivated");
    }

    private static BigDecimal defaultValue(BigDecimal value, BigDecimal defaultValue) {
        return value == null ? defaultValue : value;
    }

    private static void validateProductPrices(Product product) {
        if (product.mrp() != null && product.mrp().compareTo(product.sellingPrice()) < 0) {
            throw new IllegalArgumentException("mrp must be greater than or equal to sellingPrice");
        }
    }
}
