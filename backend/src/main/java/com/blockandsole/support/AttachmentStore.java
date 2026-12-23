package com.blockandsole.support;

import com.blockandsole.shared.error.ApiException;
import com.blockandsole.shared.error.ErrorCode;
import com.blockandsole.shared.storage.ImageInspector;
import com.blockandsole.shared.storage.ImageInspector.InspectedImage;
import com.blockandsole.shared.storage.ImageRejectedException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Private storage for support attachments (D95). Files are written under {@code app.support.attachment-root},
 * a folder no web handler serves: they are read back only through the support API after an ownership check.
 * Every file is checked by its contents (JPG, PNG or WebP only, fully decoded) and re-written without its
 * metadata, so camera location data never reaches storage.
 */
@Component
class AttachmentStore {

    private static final Logger log = LoggerFactory.getLogger(AttachmentStore.class);
    private static final SecureRandom RANDOM = new SecureRandom();
    static final Pattern SAFE_KEY = Pattern.compile("^[0-9a-f]{32}\\.(jpg|png|webp)$");

    private final Path root;
    private final SupportProperties properties;
    private final ImageInspector inspector;

    AttachmentStore(SupportProperties properties, ImageInspector inspector) {
        this.properties = properties;
        this.inspector = inspector;
        this.root = Path.of(properties.attachmentRoot()).toAbsolutePath().normalize();
    }

    /** One checked file, ready to store. */
    record Checked(InspectedImage image) {
    }

    /** Checks every file before anything is written, so one bad file refuses the whole message. */
    List<Checked> check(List<byte[]> files) {
        if (files.size() > properties.maxFiles()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Attach at most " + properties.maxFiles() + " images.");
        }
        List<Checked> out = new ArrayList<>();
        for (byte[] bytes : files) {
            if (bytes.length > properties.maxFileSize().toBytes()) {
                throw new ApiException(ErrorCode.PAYLOAD_TOO_LARGE,
                        "Each image must be " + properties.maxFileSize().toMegabytes() + " MB or smaller.");
            }
            try {
                out.add(new Checked(inspector.inspectCustomerPhoto(bytes, 1)));
            } catch (ImageRejectedException e) {
                throw new ApiException(ErrorCode.IMAGE_REJECTED, e.getMessage());
            }
        }
        return out;
    }

    /** Writes the cleaned bytes and returns the new key. */
    String store(Checked file) {
        byte[] id = new byte[16];
        RANDOM.nextBytes(id);
        String key = HexFormat.of().formatHex(id) + "." + file.image().format().extension();
        Path target = resolve(key);
        try {
            Files.createDirectories(target.getParent());
            Path tmp = Files.createTempFile(target.getParent(), "up-", ".tmp");
            Files.write(tmp, file.image().bytes());
            Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            log.error("Could not write support attachment {}", key, e);
            throw new ApiException(ErrorCode.STORAGE_UNAVAILABLE, "File storage is unavailable. Try again shortly.");
        }
        return key;
    }

    byte[] read(String key) {
        try {
            return Files.readAllBytes(resolve(key));
        } catch (IOException e) {
            log.warn("Support attachment {} could not be read", key);
            throw ApiException.notFound("Attachment");
        }
    }

    /** Best effort: used to clean up files of a message whose transaction rolled back. */
    void delete(String key) {
        try {
            Files.deleteIfExists(resolve(key));
        } catch (IOException e) {
            log.warn("Support attachment {} could not be deleted", key);
        }
    }

    private Path resolve(String key) {
        if (!SAFE_KEY.matcher(key).matches()) {
            throw new IllegalArgumentException("Unsafe attachment key");
        }
        Path p = root.resolve(key.substring(0, 2)).resolve(key).normalize();
        if (!p.startsWith(root)) {
            throw new IllegalArgumentException("Unsafe attachment key");
        }
        return p;
    }
}
