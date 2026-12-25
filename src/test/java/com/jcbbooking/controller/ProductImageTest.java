package com.jcbbooking.controller;

import com.jcbbooking.config.UploadFolder;
import com.jcbbooking.exception.GlobalExceptionHandler;
import java.nio.file.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class ProductImageTest {
    @Test void skipsMissingUploads(@TempDir Path root) throws Exception {
        ProductController controller = new ProductController(null, null, new UploadFolder(root.toString()));
        String missing = "/uploads/product/1/old.png";
        String valid = "/uploads/product/1/current.png";
        Files.createDirectories(root.resolve("product/1"));
        Files.write(root.resolve("product/1/current.png"), new byte[]{1});
        assertEquals("", controller.availableImage(missing));
        assertEquals(valid, controller.availableImage(missing + "," + valid));
        assertEquals(valid, controller.availableImage(new com.fasterxml.jackson.databind.ObjectMapper()
                .writeValueAsString(new String[]{missing, valid})));
        assertEquals(404, new GlobalExceptionHandler().missingResource().getStatusCode().value());
    }
}
