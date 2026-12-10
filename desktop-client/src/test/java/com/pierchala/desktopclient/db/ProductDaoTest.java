package com.pierchala.desktopclient.db;

import com.pierchala.synccore.model.ProductDto;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class ProductDaoTest {

    @TempDir
    Path tempDir;

    private ProductDao productDao;

    @BeforeEach
    void setUp() {
        // Point DatabaseManager to an isolated temporary SQLite file for each test
        Path tempDbFile = tempDir.resolve("test_product_storage.db");
        DatabaseManager.setDatabaseFile(tempDbFile.toAbsolutePath().toString());
        DatabaseManager.initializeDatabase();
        productDao = new ProductDao();
    }

    @Test
    void shouldDecrementStockAndNeverDropBelowZero() {
        // A product with 10 units in stock
        UUID productId = UUID.randomUUID();
        ProductDto product = new ProductDto(
                productId,
                "LAP-TEST-01",
                "Test Laptop",
                new BigDecimal("4500.00"),
                10,
                Instant.now()
        );
        productDao.upsertAll(List.of(product));

        // Deducting 4 units
        productDao.decrementStock(productId, 4);

        // Stock quantity should decrease to 6
        ProductDto afterFirstDeduction = productDao.findAll().get(0);
        assertEquals(6, afterFirstDeduction.stockQuantity());

        // Attempting to deduct more than remaining stock (e.g., 20 units)
        productDao.decrementStock(productId, 20);

        // Stock quantity should clamp at 0
        ProductDto afterExcessiveDeduction = productDao.findAll().get(0);
        assertEquals(0, afterExcessiveDeduction.stockQuantity());
    }

    @Test
    void shouldIncrementStockByProductCodeOnOrderItemRestoration() {
        // A product with 5 units in stock
        UUID productId = UUID.randomUUID();
        ProductDto product = new ProductDto(
                productId,
                "MON-TEST-27",
                "Test 27-inch Monitor",
                new BigDecimal("1200.00"),
                5,
                Instant.now()
        );
        productDao.upsertAll(List.of(product));

        // Restoring 3 units by product code
        productDao.incrementStockByCode("MON-TEST-27", 3);

        // Stock quantity should increase to 8
        ProductDto restored = productDao.findAll().get(0);
        assertEquals(8, restored.stockQuantity());
    }
}