package com.blockandsole.shared.storage;

import com.blockandsole.shared.storage.ImageRejectedException.Reason;
import com.blockandsole.shared.error.ApiException;
import com.blockandsole.shared.error.ErrorCode;
import java.awt.Graphics2D;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.Set;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.ImageOutputStream;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import org.springframework.stereotype.Component;

/**
 * Checks an uploaded image and removes its metadata. Rules (spec section 7): JPEG, PNG or WebP only,
 * detected from the bytes; at most {@code maxFileSize}; must fully decode; short side at least
 * {@code minShortSide} pixels. Metadata (EXIF, GPS, XMP, IPTC, comments) is removed without
 * re-encoding, so pixels are untouched. Colour profiles are kept so colours stay accurate.
 */
@Component
public class ImageInspector {

    /** Refuse anything that would decode to more than this many pixels (decompression bombs). */
    static final long MAX_PIXELS = 50_000_000L;
    /** Customers' photos: enough for a phone's normal 12 or 24 megapixel photo, half the memory of a staff photo (I34). */
    static final long MAX_CUSTOMER_PIXELS = 25_000_000L;
    /** An open photo takes 3 to 4 bytes per pixel, whatever the file size, so only a few are open at a time. */
    static final Semaphore OPEN_PHOTOS = new Semaphore(2, true);
    private static final int WAIT_SECONDS = 20;

    private static final Set<String> PNG_KEEP = Set.of(
            "IHDR", "PLTE", "IDAT", "IEND", "tRNS", "cHRM", "gAMA", "iCCP", "sBIT", "sRGB", "bKGD", "pHYs",
            "acTL", "fcTL", "fdAT", "cICP");

    private final StorageProperties.Limits limits;

    public ImageInspector(StorageProperties properties) {
        this.limits = properties.limits();
    }

    public InspectedImage inspect(byte[] bytes) {
        return inspect(bytes, limits.minShortSide());
    }

    /**
     * Same rules with a different minimum short side, for images shown small such as brand logos.
     * Every other rule (type from the bytes, size, full decode, metadata removal) is unchanged.
     */
    public InspectedImage inspect(byte[] bytes, int minShortSide) {
        return inspect(bytes, minShortSide, MAX_PIXELS, false);
    }

    /** A customer's photo with the usual minimum size. */
    public InspectedImage inspectCustomerPhoto(byte[] bytes) {
        return inspectCustomerPhoto(bytes, limits.minShortSide());
    }

    /**
     * The same checks for a photo sent by a customer: a lower pixel limit, and a phone photo stored sideways is turned
     * upright and saved again instead of refused (I48).
     */
    public InspectedImage inspectCustomerPhoto(byte[] bytes, int minShortSide) {
        return inspect(bytes, minShortSide, MAX_CUSTOMER_PIXELS, true);
    }

    private InspectedImage inspect(byte[] bytes, int minShortSide, long maxPixels, boolean turn) {
        if (bytes == null || bytes.length == 0) {
            throw new ImageRejectedException(Reason.EMPTY, "The file is empty.");
        }
        if (bytes.length > limits.maxFileSize().toBytes()) {
            throw new ImageRejectedException(Reason.TOO_LARGE,
                    "The image is larger than " + limits.maxFileSize().toMegabytes() + " MB.");
        }
        ImageFormat format = ImageFormat.sniff(bytes);
        if (format == null) {
            throw new ImageRejectedException(Reason.UNSUPPORTED_TYPE, "Only JPG, PNG and WebP images are accepted.");
        }

        int orientation = format == ImageFormat.JPEG ? safeOrientation(bytes) : 1;
        if (orientation != 1 && !turn) {
            // Removing EXIF would also remove the rotation flag and show the photo sideways.
            throw new ImageRejectedException(Reason.NEEDS_ROTATION,
                    "This photo is stored sideways with a camera rotation flag. Save it upright and upload it again.");
        }
        boolean open;
        try {
            open = OPEN_PHOTOS.tryAcquire(WAIT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            open = false;
        }
        if (!open) {
            throw new ApiException(ErrorCode.STORAGE_UNAVAILABLE, "Many photos are being uploaded right now. Try again shortly.");
        }
        try {
            BufferedImage decoded = decode(bytes, format, maxPixels);
            if (orientation == 1) {
                return clean(bytes, format, decoded, minShortSide);
            }
            BufferedImage upright = turnUpright(decoded, orientation);
            return clean(writeJpeg(upright), format, upright, minShortSide);
        } finally {
            OPEN_PHOTOS.release();
        }
    }

    private static InspectedImage clean(byte[] bytes, ImageFormat format, BufferedImage decoded, int minShortSide) {
        int width = decoded.getWidth();
        int height = decoded.getHeight();
        if (Math.min(width, height) < minShortSide) {
            throw new ImageRejectedException(Reason.TOO_SMALL,
                    "The image is " + width + " x " + height + " px. The short side must be at least "
                            + minShortSide + " px.");
        }

        byte[] clean;
        try {
            clean = switch (format) {
                case JPEG -> stripJpeg(bytes);
                case PNG -> stripPng(bytes);
                case WEBP -> stripWebp(bytes);
            };
        } catch (RuntimeException e) {
            throw new ImageRejectedException(Reason.CORRUPT, "The image file is damaged and could not be read.");
        }
        return new InspectedImage(clean, format, width, height, sha256Hex(clean), decoded.getColorModel().hasAlpha());
    }

    /** Turns or mirrors the pixels the way the camera's flag (2 to 8) asks. */
    private static BufferedImage turnUpright(BufferedImage in, int orientation) {
        int w = in.getWidth();
        int h = in.getHeight();
        AffineTransform t = switch (orientation) {
            case 2 -> new AffineTransform(-1, 0, 0, 1, w, 0);
            case 3 -> new AffineTransform(-1, 0, 0, -1, w, h);
            case 4 -> new AffineTransform(1, 0, 0, -1, 0, h);
            case 5 -> new AffineTransform(0, 1, 1, 0, 0, 0);
            case 6 -> new AffineTransform(0, 1, -1, 0, h, 0);
            case 7 -> new AffineTransform(0, -1, -1, 0, h, w);
            case 8 -> new AffineTransform(0, -1, 1, 0, 0, w);
            default -> new AffineTransform();
        };
        boolean sideways = orientation >= 5 && orientation <= 8;
        BufferedImage out = new BufferedImage(sideways ? h : w, sideways ? w : h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        try {
            g.drawImage(in, t, null);
        } finally {
            g.dispose();
        }
        return out;
    }

    private static byte[] writeJpeg(BufferedImage image) {
        ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ImageOutputStream stream = new MemoryCacheImageOutputStream(out)) {
            writer.setOutput(stream);
            ImageWriteParam param = writer.getDefaultWriteParam();
            param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            param.setCompressionQuality(0.9f);
            writer.write(null, new IIOImage(image, null, null), param);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } finally {
            writer.dispose();
        }
        return out.toByteArray();
    }

    private static BufferedImage decode(byte[] bytes, ImageFormat format, long maxPixels) {
        try (ImageInputStream in = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
            Iterator<ImageReader> readers = ImageIO.getImageReadersByFormatName(format.id());
            if (in == null || !readers.hasNext()) {
                throw new ImageRejectedException(Reason.UNSUPPORTED_TYPE, "This image format cannot be read.");
            }
            ImageReader reader = readers.next();
            try {
                reader.setInput(in, true, true);
                long pixels = (long) reader.getWidth(0) * reader.getHeight(0);
                if (pixels > maxPixels) {
                    throw new ImageRejectedException(Reason.TOO_LARGE,
                            "The image has too many pixels (max " + maxPixels / 1_000_000 + " megapixels).");
                }
                BufferedImage image = reader.read(0);
                if (image == null) {
                    throw new ImageRejectedException(Reason.CORRUPT, "The image file is damaged and could not be read.");
                }
                return image;
            } finally {
                reader.dispose();
            }
        } catch (IOException | RuntimeException e) {
            if (e instanceof ImageRejectedException rejected) {
                throw rejected;
            }
            throw new ImageRejectedException(Reason.CORRUPT, "The image file is damaged and could not be read.");
        }
    }

    // ---------------------------------------------------------------------------------- JPEG
    /** Drops APP1 (EXIF, XMP), APP13 (IPTC) and COM segments; keeps JFIF, ICC profile (APP2) and Adobe (APP14). */
    static byte[] stripJpeg(byte[] in) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(in.length);
        out.write(0xFF);
        out.write(0xD8);
        int i = 2;
        while (i + 4 <= in.length) {
            if ((in[i] & 0xFF) != 0xFF) {
                throw new IllegalStateException("JPEG marker expected");
            }
            int marker = in[i + 1] & 0xFF;
            if (marker == 0xFF) { // fill byte
                i++;
                continue;
            }
            if (marker == 0xDA) { // start of scan: the rest is image data
                out.write(in, i, in.length - i);
                return out.toByteArray();
            }
            int length = ((in[i + 2] & 0xFF) << 8) | (in[i + 3] & 0xFF);
            if (length < 2 || i + 2 + length > in.length) {
                throw new IllegalStateException("Bad JPEG segment length");
            }
            boolean drop = marker == 0xE1 || marker == 0xED || marker == 0xFE
                    || (marker >= 0xE3 && marker <= 0xEC) || marker == 0xEF;
            if (!drop) {
                out.write(in, i, 2 + length);
            }
            i += 2 + length;
        }
        throw new IllegalStateException("JPEG has no image data");
    }

    /** EXIF orientation (1 = upright). Read before stripping, so rotated phone photos can be refused. */
    static int jpegOrientation(byte[] in) {
        int i = 2;
        while (i + 4 <= in.length && (in[i] & 0xFF) == 0xFF) {
            int marker = in[i + 1] & 0xFF;
            if (marker == 0xDA) {
                break;
            }
            int length = ((in[i + 2] & 0xFF) << 8) | (in[i + 3] & 0xFF);
            if (marker == 0xE1 && length > 16 && new String(in, i + 4, 4, java.nio.charset.StandardCharsets.US_ASCII).equals("Exif")) {
                int tiff = i + 10;
                ByteOrder order = in[tiff] == 'I' ? ByteOrder.LITTLE_ENDIAN : ByteOrder.BIG_ENDIAN;
                ByteBuffer buf = ByteBuffer.wrap(in, 0, Math.min(in.length, i + 2 + length)).order(order);
                int ifd = tiff + buf.getInt(tiff + 4);
                int entries = buf.getShort(ifd) & 0xFFFF;
                for (int e = 0; e < entries; e++) {
                    int entry = ifd + 2 + e * 12;
                    if ((buf.getShort(entry) & 0xFFFF) == 0x0112) {
                        return buf.getShort(entry + 8) & 0xFFFF;
                    }
                }
            }
            i += 2 + length;
        }
        return 1;
    }

    private static int safeOrientation(byte[] bytes) {
        try {
            return jpegOrientation(bytes);
        } catch (RuntimeException e) {
            return 1; // unreadable EXIF: the decode step decides whether the file is usable
        }
    }

    // ----------------------------------------------------------------------------------- PNG
    /** Keeps only chunks needed to display the image correctly; drops text, EXIF and time chunks. */
    static byte[] stripPng(byte[] in) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(in.length);
        out.write(in, 0, 8);
        int i = 8;
        while (i + 12 <= in.length) {
            int length = ByteBuffer.wrap(in, i, 4).getInt();
            if (length < 0 || i + 12L + length > in.length) {
                throw new IllegalStateException("Bad PNG chunk length");
            }
            String type = new String(in, i + 4, 4, java.nio.charset.StandardCharsets.US_ASCII);
            if (PNG_KEEP.contains(type)) {
                out.write(in, i, 12 + length);
            }
            i += 12 + length;
            if (type.equals("IEND")) {
                return out.toByteArray();
            }
        }
        throw new IllegalStateException("PNG has no IEND chunk");
    }

    // ---------------------------------------------------------------------------------- WebP
    /** Drops EXIF and XMP chunks and clears their flags in the VP8X header. */
    static byte[] stripWebp(byte[] in) {
        ByteArrayOutputStream body = new ByteArrayOutputStream(in.length);
        int vp8xOffset = -1;
        int i = 12;
        while (i + 8 <= in.length) {
            String type = new String(in, i, 4, java.nio.charset.StandardCharsets.US_ASCII);
            int size = ByteBuffer.wrap(in, i + 4, 4).order(ByteOrder.LITTLE_ENDIAN).getInt();
            if (size < 0 || i + 8L + size > in.length) {
                throw new IllegalStateException("Bad WebP chunk size");
            }
            int padded = size + (size & 1);
            int chunkEnd = Math.min(in.length, i + 8 + padded);
            if (!type.equals("EXIF") && !type.equals("XMP ")) {
                if (type.equals("VP8X")) {
                    vp8xOffset = body.size();
                }
                body.write(in, i, chunkEnd - i);
            }
            i = chunkEnd;
        }
        byte[] chunks = body.toByteArray();
        if (vp8xOffset >= 0) {
            chunks[vp8xOffset + 8] &= (byte) ~0x0C; // clear EXIF (0x08) and XMP (0x04) flags
        }
        ByteBuffer out = ByteBuffer.allocate(12 + chunks.length).order(ByteOrder.LITTLE_ENDIAN);
        out.put(in, 0, 4).putInt(4 + chunks.length).put(in, 8, 4).put(chunks);
        return out.array();
    }

    public static String sha256Hex(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** A checked image with metadata removed. */
    public record InspectedImage(byte[] bytes, ImageFormat format, int width, int height, String sha256, boolean hasAlpha) {
    }
}
