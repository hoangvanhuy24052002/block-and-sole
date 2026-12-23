package com.blockandsole.shared.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.blockandsole.TestImages;
import com.blockandsole.shared.storage.ImageRejectedException.Reason;
import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.zip.CRC32;
import org.junit.jupiter.api.Test;
import org.springframework.util.unit.DataSize;

class ImageInspectorTest {

    private final ImageInspector inspector = new ImageInspector(new StorageProperties(StorageProvider.LOCAL,
            new StorageProperties.Local("./x", "/media"), "",
            new StorageProperties.Limits(DataSize.ofMegabytes(10), 1000, 12, List.of(320, 640))));

    @Test
    void acceptsAValidPngAndReportsItsSize() {
        var result = inspector.inspect(TestImages.png(1200, 1000, Color.WHITE));
        assertThat(result.format()).isEqualTo(ImageFormat.PNG);
        assertThat(result.width()).isEqualTo(1200);
        assertThat(result.height()).isEqualTo(1000);
        assertThat(result.sha256()).hasSize(64);
    }

    @Test
    void refusesATextFileRenamedToPng() {
        byte[] text = "this is not an image, just a renamed text file".getBytes(StandardCharsets.UTF_8);
        assertThatThrownBy(() -> inspector.inspect(text))
                .isInstanceOfSatisfying(ImageRejectedException.class, e -> assertThat(e.reason()).isEqualTo(Reason.UNSUPPORTED_TYPE));
    }

    @Test
    void refusesSvg() {
        byte[] svg = "<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"2000\" height=\"2000\"/>".getBytes(StandardCharsets.UTF_8);
        assertThatThrownBy(() -> inspector.inspect(svg))
                .isInstanceOfSatisfying(ImageRejectedException.class, e -> assertThat(e.reason()).isEqualTo(Reason.UNSUPPORTED_TYPE));
    }

    @Test
    void refusesImagesWithAShortSideUnder1000px() {
        assertThatThrownBy(() -> inspector.inspect(TestImages.png(2000, 999, Color.WHITE)))
                .isInstanceOfSatisfying(ImageRejectedException.class, e -> assertThat(e.reason()).isEqualTo(Reason.TOO_SMALL));
    }

    @Test
    void refusesFilesOverTheSizeLimit() {
        byte[] big = new byte[(int) DataSize.ofMegabytes(10).toBytes() + 1];
        assertThatThrownBy(() -> inspector.inspect(big))
                .isInstanceOfSatisfying(ImageRejectedException.class, e -> assertThat(e.reason()).isEqualTo(Reason.TOO_LARGE));
    }

    @Test
    void refusesTruncatedImages() {
        byte[] png = TestImages.png(1200, 1200, Color.WHITE);
        byte[] cut = java.util.Arrays.copyOf(png, png.length / 3);
        assertThatThrownBy(() -> inspector.inspect(cut))
                .isInstanceOfSatisfying(ImageRejectedException.class, e -> assertThat(e.reason()).isEqualTo(Reason.CORRUPT));
    }

    @Test
    void removesTextMetadataFromPngWithoutTouchingPixels() {
        byte[] png = TestImages.png(1200, 1200, Color.WHITE);
        byte[] withText = insertChunkAfterHeader(png, "tEXt", "GPS\0Lat 43.65 Lon -79.38".getBytes(StandardCharsets.ISO_8859_1));
        assertThat(new String(withText, StandardCharsets.ISO_8859_1)).contains("Lat 43.65");

        var result = inspector.inspect(withText);
        assertThat(new String(result.bytes(), StandardCharsets.ISO_8859_1)).doesNotContain("Lat 43.65").doesNotContain("tEXt");
        assertThat(result.bytes()).isEqualTo(png); // only the added chunk is gone
    }

    @Test
    void removesExifFromJpeg() {
        byte[] jpeg = TestImages.jpeg(1200, 1200, Color.WHITE);
        byte[] exif = buildExifSegment(1, "GPS 43.65 -79.38");
        byte[] withExif = new byte[jpeg.length + exif.length];
        System.arraycopy(jpeg, 0, withExif, 0, 2);
        System.arraycopy(exif, 0, withExif, 2, exif.length);
        System.arraycopy(jpeg, 2, withExif, 2 + exif.length, jpeg.length - 2);

        var result = inspector.inspect(withExif);
        assertThat(new String(result.bytes(), StandardCharsets.ISO_8859_1)).doesNotContain("GPS 43.65").doesNotContain("Exif");
        assertThat(result.bytes()).isEqualTo(jpeg);
    }

    @Test
    void refusesJpegThatReliesOnARotationFlag() {
        byte[] jpeg = TestImages.jpeg(1200, 1200, Color.WHITE);
        byte[] exif = buildExifSegment(6, "x");
        byte[] rotated = new byte[jpeg.length + exif.length];
        System.arraycopy(jpeg, 0, rotated, 0, 2);
        System.arraycopy(exif, 0, rotated, 2, exif.length);
        System.arraycopy(jpeg, 2, rotated, 2 + exif.length, jpeg.length - 2);
        assertThatThrownBy(() -> inspector.inspect(rotated))
                .isInstanceOfSatisfying(ImageRejectedException.class, e -> assertThat(e.reason()).isEqualTo(Reason.NEEDS_ROTATION));
    }

    @Test
    void removesExifAndXmpChunksFromWebp() {
        ByteArrayOutputStream chunks = new ByteArrayOutputStream();
        writeRiffChunk(chunks, "VP8X", new byte[] {0x0C, 0, 0, 0, 0, 0, 0, 0, 0, 0}); // EXIF + XMP flags set
        writeRiffChunk(chunks, "VP8L", new byte[] {0x2F, 1, 2, 3, 4});
        writeRiffChunk(chunks, "EXIF", "GPS 43.65".getBytes(StandardCharsets.US_ASCII));
        writeRiffChunk(chunks, "XMP ", "<x:xmpmeta/>".getBytes(StandardCharsets.US_ASCII));
        byte[] body = chunks.toByteArray();
        ByteBuffer webp = ByteBuffer.allocate(12 + body.length).order(ByteOrder.LITTLE_ENDIAN);
        webp.put("RIFF".getBytes(StandardCharsets.US_ASCII)).putInt(4 + body.length)
                .put("WEBP".getBytes(StandardCharsets.US_ASCII)).put(body);

        byte[] stripped = ImageInspector.stripWebp(webp.array());
        String text = new String(stripped, StandardCharsets.ISO_8859_1);
        assertThat(text).doesNotContain("GPS").doesNotContain("xmpmeta").contains("VP8L");
        assertThat(stripped[20] & 0x0C).isZero(); // flags cleared
        assertThat(ByteBuffer.wrap(stripped, 4, 4).order(ByteOrder.LITTLE_ENDIAN).getInt()).isEqualTo(stripped.length - 8);
    }

    // ---- helpers to build test files

    private static byte[] insertChunkAfterHeader(byte[] png, String type, byte[] data) {
        int afterIhdr = 8 + 12 + 13;
        ByteBuffer chunk = ByteBuffer.allocate(12 + data.length);
        chunk.putInt(data.length).put(type.getBytes(StandardCharsets.US_ASCII)).put(data);
        CRC32 crc = new CRC32();
        crc.update(type.getBytes(StandardCharsets.US_ASCII));
        crc.update(data);
        chunk.putInt((int) crc.getValue());
        byte[] out = new byte[png.length + chunk.capacity()];
        System.arraycopy(png, 0, out, 0, afterIhdr);
        System.arraycopy(chunk.array(), 0, out, afterIhdr, chunk.capacity());
        System.arraycopy(png, afterIhdr, out, afterIhdr + chunk.capacity(), png.length - afterIhdr);
        return out;
    }

    /** APP1 Exif segment, big-endian TIFF, with one orientation entry and a trailing comment string. */
    private static byte[] buildExifSegment(int orientation, String note) {
        byte[] noteBytes = note.getBytes(StandardCharsets.US_ASCII);
        ByteBuffer tiff = ByteBuffer.allocate(8 + 2 + 12 + 4 + noteBytes.length);
        tiff.put((byte) 'M').put((byte) 'M').putShort((short) 42).putInt(8);
        tiff.putShort((short) 1);
        tiff.putShort((short) 0x0112).putShort((short) 3).putInt(1).putShort((short) orientation).putShort((short) 0);
        tiff.putInt(0).put(noteBytes);
        byte[] payload = tiff.array();
        int length = 2 + 6 + payload.length;
        ByteBuffer seg = ByteBuffer.allocate(2 + length);
        seg.put((byte) 0xFF).put((byte) 0xE1).putShort((short) length).put("Exif\0\0".getBytes(StandardCharsets.US_ASCII)).put(payload);
        return seg.array();
    }

    private static void writeRiffChunk(ByteArrayOutputStream out, String type, byte[] data) {
        ByteBuffer header = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN);
        header.put(type.getBytes(StandardCharsets.US_ASCII)).putInt(data.length);
        out.writeBytes(header.array());
        out.writeBytes(data);
        if ((data.length & 1) == 1) {
            out.write(0);
        }
    }

    /** I34: at most two photos are open at a time; the next one waits its turn. */
    @Test
    void onlyTwoPhotosAreOpenAtATime() throws Exception {
        ImageInspector.OPEN_PHOTOS.acquire(2);
        java.util.concurrent.CompletableFuture<?> third;
        try {
            third = java.util.concurrent.CompletableFuture.supplyAsync(
                    () -> inspector.inspect(TestImages.png(1200, 1000, Color.WHITE)));
            Thread.sleep(400);
            assertThat(third.isDone()).as("waits").isFalse();
        } finally {
            ImageInspector.OPEN_PHOTOS.release(2);
        }
        third.get(20, java.util.concurrent.TimeUnit.SECONDS);
        assertThat(ImageInspector.OPEN_PHOTOS.availablePermits()).isEqualTo(2);
    }

    /** I48: every rotation flag gives an upright photo: the dark corner always ends up at the top left. */
    @Test
    void turnsPhonePhotosUprightForEveryFlag() throws Exception {
        for (int flag = 1; flag <= 8; flag++) {
            var result = inspector.inspectCustomerPhoto(TestImages.jpegToShowUpright(flag), 1);
            assertThat(result.width()).as("flag " + flag).isEqualTo(80);
            assertThat(result.height()).as("flag " + flag).isEqualTo(48);
            var shown = javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(result.bytes()));
            assertThat(new Color(shown.getRGB(4, 4)).getRed()).as("corner, flag " + flag).isLessThan(90);
            assertThat(new Color(shown.getRGB(75, 4)).getRed()).as("right, flag " + flag).isGreaterThan(200);
            assertThat(new Color(shown.getRGB(4, 43)).getRed()).as("bottom, flag " + flag).isGreaterThan(200);
        }
    }
}
