package com.blockandsole;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import javax.imageio.ImageIO;

/** Synthetic images generated in memory for tests. Never used as seed or storefront content. */
public final class TestImages {

    private TestImages() {
    }

    public static byte[] png(int width, int height, Color colour) {
        return write(image(width, height, colour), "png");
    }

    public static byte[] jpeg(int width, int height, Color colour) {
        return write(image(width, height, colour), "jpeg");
    }

    private static BufferedImage image(int width, int height, Color colour) {
        BufferedImage img = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(colour);
        g.fillRect(0, 0, width, height);
        g.setColor(Color.DARK_GRAY);
        g.fillRect(width / 4, height / 3, width / 2, height / 3);
        g.dispose();
        return img;
    }

    private static byte[] write(BufferedImage img, String format) {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ImageIO.write(img, format, out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** A tiny file whose header claims {@code width} x {@code height} pixels, like a decompression bomb. */
    public static byte[] pngClaiming(int width, int height) {
        byte[] png = png(10, 10, Color.GRAY);
        java.nio.ByteBuffer.wrap(png).putInt(16, width).putInt(20, height);
        java.util.zip.CRC32 crc = new java.util.zip.CRC32();
        crc.update(png, 12, 17);
        java.nio.ByteBuffer.wrap(png).putInt(29, (int) crc.getValue());
        return png;
    }

    /** A JPEG with the camera's rotation flag, as phones save them (6 = turn a quarter clockwise to show it). */
    public static byte[] jpegWithOrientation(int width, int height, int orientation) {
        return withOrientation(jpeg(width, height, Color.WHITE), orientation);
    }

    private static byte[] withOrientation(byte[] jpeg, int orientation) {
        java.nio.ByteBuffer exif = java.nio.ByteBuffer.allocate(36);
        exif.put((byte) 0xFF).put((byte) 0xE1).putShort((short) 34)
                .put("Exif\0\0".getBytes(java.nio.charset.StandardCharsets.US_ASCII))
                .put((byte) 'M').put((byte) 'M').putShort((short) 42).putInt(8).putShort((short) 1)
                .putShort((short) 0x0112).putShort((short) 3).putInt(1).putShort((short) orientation).putShort((short) 0)
                .putInt(0);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(jpeg, 0, 2);
        out.writeBytes(exif.array());
        out.write(jpeg, 2, jpeg.length - 2);
        return out.toByteArray();
    }

    /** An 80 x 48 picture, dark at the top left, stored the way a camera held at {@code flag} stores it. */
    public static byte[] jpegToShowUpright(int flag) {
        boolean sideways = flag >= 5;
        BufferedImage stored = new BufferedImage(sideways ? 48 : 80, sideways ? 80 : 48, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < 48; y++) {
            for (int x = 0; x < 80; x++) {
                int rgb = x < 16 && y < 16 ? 0x202020 : 0xF0F0F0;
                // The EXIF table: where the shown pixel (x, y) sits in the stored rows and columns.
                switch (flag) {
                    case 2 -> stored.setRGB(79 - x, y, rgb);
                    case 3 -> stored.setRGB(79 - x, 47 - y, rgb);
                    case 4 -> stored.setRGB(x, 47 - y, rgb);
                    case 5 -> stored.setRGB(y, x, rgb);
                    case 6 -> stored.setRGB(y, 79 - x, rgb);
                    case 7 -> stored.setRGB(47 - y, 79 - x, rgb);
                    case 8 -> stored.setRGB(47 - y, x, rgb);
                    default -> stored.setRGB(x, y, rgb);
                }
            }
        }
        return withOrientation(write(stored, "jpeg"), flag);
    }
}
