package com.jcbbooking;

import com.jcbbooking.config.UploadFolder;
import com.jcbbooking.service.ImageStorage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class ImageStorageTest {
    @TempDir Path root;

    @Test void usesConfiguredUploadRootOnWindowsAndLinux() {
        String configured = "/opt/microservice/upload/images";
        Path expected = Path.of(java.io.File.separatorChar == '\\' ? "C:" + configured : configured);
        assertEquals(expected, new UploadFolder(configured).root());
        assertEquals(root, new UploadFolder(root.toString()).root());
    }

    @Test void preservesOriginalBytesAndUsesUniqueNames() throws Exception {
        var folder = new UploadFolder(root.toString());
        var bytes = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(20, 16, BufferedImage.TYPE_INT_ARGB), "png", bytes);
        var file = new MockMultipartFile("file", "image.png", "image/png", bytes.toByteArray());
        String first = ImageStorage.store(folder.root(), "vehicle-icons", file);
        assertTrue(first.startsWith("/uploads/vehicle-icons/"));
        assertNotEquals(first, ImageStorage.store(folder.root(), "vehicle-icons", file));
        assertArrayEquals(bytes.toByteArray(), Files.readAllBytes(root.resolve(first.substring("/uploads/".length()))));
        assertTrue(ImageStorage.store(folder.root(), "proof/19", file).startsWith("/uploads/proof/19/"));
    }

    @Test void rejectsInvalidContent() {
        assertThrows(IllegalArgumentException.class, () -> ImageStorage.store(root,"vehicle-icons",
            new MockMultipartFile("file","fake.png","image/png","text".getBytes())));
    }
}
