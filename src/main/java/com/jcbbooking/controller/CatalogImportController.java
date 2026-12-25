package com.jcbbooking.controller;

import com.jcbbooking.service.CatalogImport;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import java.io.IOException;
import java.util.Map;

@RestController
@RequiredArgsConstructor
public class CatalogImportController {
    private final CatalogImport catalog;

    @PostMapping("/api/v1/admin/vehicle-masters/chennai-rates")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<?> applyChennaiRates() throws IOException {
        return ResponseEntity.ok(Map.of("success", true, "message", catalog.applyChennaiRates()));
    }

    @PostMapping("/api/v1/admin/vehicle-masters/import-catalog")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<?> install() throws IOException {
        try {
            return ResponseEntity.ok(Map.of("success", true, "message", catalog.install()));
        } catch (IllegalStateException conflict) {
            return ResponseEntity.status(409).body(Map.of("success", false, "message", conflict.getMessage()));
        }
    }
}
