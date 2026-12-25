package com.jcbbooking.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import java.nio.file.Path;

@Component
public class UploadFolder {
    private final Path root;

    public UploadFolder(@Value("${core.fileTransfer.primaryUploadFolder}") String configured) {
        // A Unix-style root has no drive letter on Windows. Keep it independent of the launch directory.
        Path path = Path.of(configured);
        if (java.io.File.separatorChar == '\\' && configured.startsWith("/") && !configured.startsWith("//")) {
            path = Path.of("C:" + configured);
        }
        root = path.toAbsolutePath().normalize();
        org.slf4j.LoggerFactory.getLogger(UploadFolder.class).info("Upload directory {}", root);
    }

    public Path root() { return root; }
}
