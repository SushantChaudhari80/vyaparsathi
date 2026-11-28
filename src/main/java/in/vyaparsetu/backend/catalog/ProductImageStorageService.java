package in.vyaparsetu.backend.catalog;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

@Service
public class ProductImageStorageService {

    private static final Set<String> ALLOWED_EXTENSIONS =
            Set.of("jpg", "jpeg", "png", "webp");

    private final Path uploadDirectory;
    private final String publicPath;

    public ProductImageStorageService(
            @Value("${app.upload.directory:uploads}") String uploadDirectory,
            @Value("${app.upload.public-path:/uploads}") String publicPath) {
        this.uploadDirectory = Path.of(uploadDirectory).toAbsolutePath().normalize();
        this.publicPath = publicPath.endsWith("/")
                ? publicPath.substring(0, publicPath.length() - 1)
                : publicPath;
    }

    public String store(MultipartFile image) {
        String contentType = image.getContentType();
        if (contentType == null || !contentType.toLowerCase(Locale.ROOT).startsWith("image/")) {
            throw new IllegalArgumentException("Image must be a valid image file");
        }

        String extension = getExtension(image.getOriginalFilename());
        if (!ALLOWED_EXTENSIONS.contains(extension)) {
            throw new IllegalArgumentException("Only JPG, JPEG, PNG and WEBP images are allowed");
        }

        try {
            Files.createDirectories(uploadDirectory);
            String filename = UUID.randomUUID() + "." + extension;
            Files.copy(
                    image.getInputStream(),
                    uploadDirectory.resolve(filename),
                    StandardCopyOption.REPLACE_EXISTING);
            return publicPath + "/" + filename;
        } catch (IOException exception) {
            throw new IllegalArgumentException("Could not store product image");
        }
    }

    public Path getUploadDirectory() {
        return uploadDirectory;
    }

    private static String getExtension(String filename) {
        if (filename == null) {
            return "";
        }
        int separator = filename.lastIndexOf('.');
        if (separator < 0) {
            return "";
        }
        return filename.substring(separator + 1).toLowerCase(Locale.ROOT);
    }
}
