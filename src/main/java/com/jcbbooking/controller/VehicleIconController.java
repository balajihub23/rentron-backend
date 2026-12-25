package com.jcbbooking.controller;

import com.jcbbooking.config.UploadFolder;
import com.jcbbooking.model.Role;
import com.jcbbooking.security.CustomUserDetails;
import com.jcbbooking.util.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;

@RestController
@RequiredArgsConstructor
public class VehicleIconController {
    private final UploadFolder uploads;

    @PostMapping(value="/api/v1/admin/vehicle-masters/icon", consumes="multipart/form-data")
    public ResponseEntity<ApiResponse<String>> upload(@RequestParam("file") MultipartFile file,
            @AuthenticationPrincipal CustomUserDetails user) throws IOException {
        if (user == null || user.getUser() == null || user.getUser().getRole() != Role.ADMIN)
            return ResponseEntity.status(403).body(ApiResponse.error("Administrator access required"));
        try {
            String url = com.jcbbooking.service.ImageStorage.store(uploads.root(), "vehicle-icons", file);
            return ResponseEntity.ok(ApiResponse.success("Image uploaded", url));
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.badRequest().body(ApiResponse.error(ex.getMessage()));
        }
    }
}
