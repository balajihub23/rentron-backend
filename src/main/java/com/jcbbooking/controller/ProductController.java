package com.jcbbooking.controller;

import com.jcbbooking.model.Product;
import com.jcbbooking.repository.ProductRepository;
import com.jcbbooking.util.ApiResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1/products")
@RequiredArgsConstructor
@Slf4j
public class ProductController {

    private final ProductRepository productRepository;
    private final com.jcbbooking.repository.PricingRepository pricingRepository;

    @GetMapping
    public ResponseEntity<ApiResponse<List<Product>>> getAllProducts() {
        log.info("REST request to get all products");
        return ResponseEntity.ok(ApiResponse.success("Products retrieved successfully", productRepository.findAll()));
    }

    // Keep the stored gallery intact when local and production upload folders differ.
    String availableImage(String gallery) {
        if (gallery == null || gallery.isBlank()) return "";
        String value = gallery.trim();
        if (value.startsWith("data:")) return value;
        String[] images;
        try {
            images = value.startsWith("[")
                    ? new com.fasterxml.jackson.databind.ObjectMapper().readValue(value, String[].class)
                    : value.split(",");
        } catch (java.io.IOException invalidGallery) {
            return "";
        }
        for (String image : images) {
            if (image == null || image.isBlank()) continue;
            image = image.trim();
            if (!image.startsWith("/uploads/")) {
                if (image.startsWith("https://") || image.startsWith("http://") || image.startsWith("data:image/")) return image;
                continue;
            }
            try {
                var path = uploads.root().resolve(image.substring("/uploads/".length())).normalize();
                if (path.startsWith(uploads.root()) && java.nio.file.Files.isRegularFile(path)) return image;
            } catch (java.nio.file.InvalidPathException ignored) {
                // Continue to the next entry in legacy galleries.
            }
        }
        return "";
    }

    private Product bookingView(Product product) {
        Product view = new Product();
        org.springframework.beans.BeanUtils.copyProperties(product, view);
        view.setImageUrl(availableImage(product.getImageUrl()));
        return view;
    }

    @GetMapping("/bookable")
    public ResponseEntity<ApiResponse<List<Product>>> bookable() {
        var priced = pricingRepository.findAll().stream().filter(p -> Boolean.TRUE.equals(p.getActive()))
                .map(p -> p.getProductId()).collect(java.util.stream.Collectors.toSet());
        return ResponseEntity.ok(ApiResponse.success("Available products", productRepository.findAll().stream()
                .filter(p -> Boolean.TRUE.equals(p.getActive()) && priced.contains(p.getId())).map(this::bookingView).toList()));
    }

    @GetMapping("/machinery-catalog")
    public ResponseEntity<ApiResponse<List<java.util.Map<String, Object>>>> getMachineryCatalog() {
        log.info("REST request to get dynamic machinery catalog");
        List<Product> machineryProducts = productRepository.findAll().stream()
                .filter(p -> Boolean.TRUE.equals(p.getActive()))
                .filter(p -> "HEAVY_EQUIPMENT".equalsIgnoreCase(p.getProductType())
                        || "JCB".equalsIgnoreCase(p.getProductType())
                        || "MACHINERY".equalsIgnoreCase(p.getProductType())
                        || "EXCAVATOR".equalsIgnoreCase(p.getProductType()) || "CRANE".equalsIgnoreCase(p.getProductType())
                        || "EQUIPMENT".equalsIgnoreCase(p.getProductType()))
                .toList();

        List<java.util.Map<String, Object>> result = new java.util.ArrayList<>();
        var activeRates = pricingRepository.findAll().stream()
                .filter(rate -> Boolean.TRUE.equals(rate.getActive()))
                .collect(java.util.stream.Collectors.toMap(com.jcbbooking.model.Pricing::getProductId, rate -> rate));
        for (Product p : machineryProducts) {
            com.jcbbooking.model.Pricing pricing = activeRates.get(p.getId());
            if (pricing == null) continue;
            java.util.Map<String, Object> item = new java.util.HashMap<>();
            item.put("id", p.getCode() != null ? p.getCode().toLowerCase() : String.valueOf(p.getId()));
            item.put("productId", p.getId());
            item.put("name", p.getName());
            item.put("code", p.getCode());
            item.put("category", p.getCategory() != null ? p.getCategory() : "Construction");
            item.put("type", p.getCategory() != null ? p.getCategory() : "Heavy Equipment");
            item.put("hourlyRate", (pricing != null && pricing.getPerHourPrice() != null && pricing.getPerHourPrice() > 0)
                    ? pricing.getPerHourPrice()
                    : (pricing != null && pricing.getBasePrice() != null ? pricing.getBasePrice() : 0.0));
            item.put("dailyRate", (pricing != null && pricing.getDailyRate() != null && pricing.getDailyRate() > 0)
                    ? pricing.getDailyRate()
                    : 8000.0);
            item.put("advancePercentage", 30);
            item.put("image", availableImage(p.getImageUrl()));
            item.put("specs", p.getDescription());
            item.put("description", p.getDescription() != null ? p.getDescription() : p.getName());
            result.add(item);
        }
        return ResponseEntity.ok(ApiResponse.success("Machinery catalog retrieved successfully", result));
    }

    @GetMapping("/{id}")
    public ResponseEntity<ApiResponse<Product>> getProductById(@PathVariable Long id) {
        log.info("REST request to get product by id: {}", id);
        return productRepository.findById(id)
                .map(product -> ResponseEntity.ok(ApiResponse.success("Product retrieved successfully", product)))
                .orElse(ResponseEntity.notFound().build());
    }

    @PostMapping
    @Transactional
    public ResponseEntity<ApiResponse<Product>> saveProduct(@RequestBody Product product) {
        log.info("REST request to save product: {}", product);
        boolean isNew = (product.getId() == null || product.getId() == 0);

        if (isNew) {
            product.setId(null);
            if (productRepository.existsByCode(product.getCode())) {
                return ResponseEntity.badRequest().body(ApiResponse.error("Product code already exists: " + product.getCode()));
            }
        } else {
            Product existing = productRepository.findById(product.getId()).orElse(null);
            if (existing == null) {
                return ResponseEntity.notFound().build();
            }
            existing.setName(product.getName());
            existing.setCode(product.getCode());
            existing.setProductType(product.getProductType());
            existing.setCategory(product.getCategory());
            existing.setDescription(product.getDescription());
            if (product.getImageUrl() != null) existing.setImageUrl(product.getImageUrl());
            if (product.getActive() != null) {
                existing.setActive(product.getActive());
            }
            product = existing;
        }

        Product saved = productRepository.save(product);
        return ResponseEntity.ok(ApiResponse.success(isNew ? "Product created successfully" : "Product updated successfully", saved));
    }

    private final com.jcbbooking.config.UploadFolder uploads;

    @PostMapping("/{id}/upload-images")
    public ResponseEntity<ApiResponse<Product>> uploadProductImages(
            @PathVariable Long id,
            @RequestParam("files") org.springframework.web.multipart.MultipartFile[] files) {
        log.info("REST request to upload {} files for product ID: {}", files != null ? files.length : 0, id);
        Product product = productRepository.findById(id).orElse(null);
        if (product == null) {
            return ResponseEntity.notFound().build();
        }

        try {
            String baseDirStr = uploads.root().toString();
            String targetFolderStr = baseDirStr + java.io.File.separator + "product" + java.io.File.separator + id;
            java.io.File targetFolder = new java.io.File(targetFolderStr);
            if (!targetFolder.exists()) {
                targetFolder.mkdirs();
            }

            java.util.List<String> uploadedUrls = new java.util.ArrayList<>();
            if (files != null) {
                for (org.springframework.web.multipart.MultipartFile file : files) {
                    if (file.isEmpty()) continue;
                    String originalFilename = file.getOriginalFilename();
                    String cleanName = java.util.UUID.randomUUID() + "_" + (originalFilename != null ? originalFilename.replaceAll("[^a-zA-Z0-9._-]", "_") : "image.jpg");
                    
                    java.nio.file.Path destinationPath = java.nio.file.Paths.get(targetFolderStr, cleanName);
                    java.nio.file.Files.copy(file.getInputStream(), destinationPath, java.nio.file.StandardCopyOption.REPLACE_EXISTING);

                    uploadedUrls.add("/uploads/product/" + id + "/" + cleanName);
                }
            }

            java.util.List<String> currentList = new java.util.ArrayList<>();
            String existingStr = product.getImageUrl();
            if (existingStr != null && !existingStr.trim().isEmpty()) {
                if (existingStr.trim().startsWith("[")) {
                    currentList.addAll(java.util.Arrays.asList(new com.fasterxml.jackson.databind.ObjectMapper()
                            .readValue(existingStr, String[].class)));
                } else if (existingStr.startsWith("data:")) {
                    currentList.add(existingStr);
                } else {
                    for (String part : existingStr.split(",")) if (!part.isBlank()) currentList.add(part.trim());
                }
            }
            currentList.addAll(uploadedUrls);
            product.setImageUrl(currentList.stream().anyMatch(url -> url.startsWith("data:"))
                    ? new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(currentList)
                    : String.join(",",currentList));
            Product saved = productRepository.save(product);
            return ResponseEntity.ok(ApiResponse.success("Images uploaded", saved));
        } catch (Exception e) {
            log.error("Error saving product images", e);
            return ResponseEntity.internalServerError().body(ApiResponse.error("Image upload failed"));
        }
    }

    @DeleteMapping("/{id}")
    @Transactional
    public ResponseEntity<ApiResponse<Void>> deleteProduct(@PathVariable Long id) {
        log.info("REST request to delete product ID: {}", id);
        if (!productRepository.existsById(id)) {
            return ResponseEntity.notFound().build();
        }
        productRepository.deleteById(id);
        return ResponseEntity.ok(ApiResponse.success("Product deleted successfully"));
    }
}
