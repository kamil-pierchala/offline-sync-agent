package com.pierchala.syncserver.controller;

import com.pierchala.synccore.model.ProductDto;
import com.pierchala.syncserver.entity.ProductEntity;
import com.pierchala.syncserver.repository.ProductRepository;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/inventory/products")
public class ProductController {

    private final ProductRepository productRepository;

    public ProductController(ProductRepository productRepository) {
        this.productRepository = productRepository;
    }

    @GetMapping
    public ResponseEntity<List<ProductDto>> getAllProducts() {
        List<ProductDto> products = productRepository.findAll().stream()
                .map(this::toDto)
                .toList();
        return ResponseEntity.ok(products);
    }

    @GetMapping("/sync")
    public ResponseEntity<List<ProductDto>> pullProductsSince(
            @RequestParam(name = "since", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
            Instant since) {
        Instant querySince = (since != null) ? since : Instant.EPOCH;
        List<ProductDto> products = productRepository.findByUpdatedAtAfterOrderByUpdatedAtAsc(querySince).stream()
                .map(this::toDto)
                .toList();
        return ResponseEntity.ok(products);
    }

    @PostMapping
    public ResponseEntity<ProductDto> createProduct(@RequestBody ProductDto dto) {
        UUID id = (dto.id() != null) ? dto.id() : UUID.randomUUID();
        ProductEntity entity = new ProductEntity(
                id,
                dto.productCode(),
                dto.name(),
                dto.unitPrice(),
                dto.stockQuantity(),
                Instant.now()
        );
        ProductEntity saved = productRepository.save(entity);
        return ResponseEntity.ok(toDto(saved));
    }

    @PostMapping("/{id}/receive-stock")
    public ResponseEntity<ProductDto> receiveStock(@PathVariable UUID id, @RequestParam int quantity) {
        return productRepository.findById(id)
                .map(product -> {
                    product.setStockQuantity(product.getStockQuantity() + Math.max(0, quantity));
                    product.setUpdatedAt(Instant.now());
                    ProductEntity saved = productRepository.save(product);
                    return ResponseEntity.ok(toDto(saved));
                })
                .orElse(ResponseEntity.notFound().build());
    }

    @PostMapping("/{id}/issue-stock")
    public ResponseEntity<ProductDto> issueStock(@PathVariable UUID id, @RequestParam int quantity) {
        return productRepository.findById(id)
                .map(product -> {
                    int updatedStock = Math.max(0, product.getStockQuantity() - Math.max(0, quantity));
                    product.setStockQuantity(updatedStock);
                    product.setUpdatedAt(Instant.now());
                    ProductEntity saved = productRepository.save(product);
                    return ResponseEntity.ok(toDto(saved));
                })
                .orElse(ResponseEntity.notFound().build());
    }

    private ProductDto toDto(ProductEntity entity) {
        return new ProductDto(
                entity.getId(),
                entity.getProductCode(),
                entity.getName(),
                entity.getUnitPrice(),
                entity.getStockQuantity(),
                entity.getUpdatedAt()
        );
    }
}