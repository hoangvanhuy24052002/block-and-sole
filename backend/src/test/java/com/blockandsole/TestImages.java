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
}
