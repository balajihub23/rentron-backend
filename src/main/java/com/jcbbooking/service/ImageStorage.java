package com.jcbbooking.service;

import org.springframework.web.multipart.MultipartFile;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

public final class ImageStorage {
    private ImageStorage() {}

    public static String store(Path root, String directory, MultipartFile file) throws IOException {
        if (file.isEmpty() || file.getSize() > 15L * 1024 * 1024)
            throw new IllegalArgumentException("Choose an image up to 15 MB");
        try (var input = new java.io.BufferedInputStream(file.getInputStream())) {
            input.mark(12);
            String header = java.util.HexFormat.of().formatHex(input.readNBytes(12));
            input.reset();
            String extension;
            if (header.startsWith("ffd8ff")) extension = ".jpg";
            else if (header.startsWith("89504e470d0a1a0a")) extension = ".png";
            else if (header.matches("52494646.{8}57454250")) extension = ".webp";
            else throw new IllegalArgumentException("Choose a JPEG, PNG or WebP image");
            var folder = Files.createDirectories(root.resolve(directory));
            var target = folder.resolve(UUID.randomUUID() + extension);
            Files.copy(input, target);
            return "/uploads/" + directory + "/" + target.getFileName();
        }
    }
}
