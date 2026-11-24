/* Darkroom - GPL-2.0-or-later. */
package org.darkroom.desktop;

import org.darkroom.DevelopSettings;
import org.darkroom.FilmLook;
import org.darkroom.FilmStock;
import org.darkroom.DesktopExif;
import java.awt.image.BufferedImage;
import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Locale;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;

final class Processor {
    static boolean accepts(Path path) {
        String s = path.getFileName().toString().toLowerCase(Locale.ROOT);
        return s.endsWith(".jpg") || s.endsWith(".jpeg") || s.endsWith(".arw") || s.endsWith(".dng")
            || s.endsWith(".nef") || s.endsWith(".cr2") || s.endsWith(".raf");
    }

    static Path develop(Path source, FilmStock stock, DevelopSettings settings, Path outputDir, Path decoder) throws IOException, InterruptedException {
        return develop(source, stock, settings, outputDir, decoder, false);
    }

    static Path develop(Path source, FilmStock stock, DevelopSettings settings, Path outputDir, Path decoder,
            boolean autoWhiteBalance) throws IOException, InterruptedException {
        if (!Files.isRegularFile(source)) throw new IOException("Cannot read photo: " + source);
        String name = source.getFileName().toString();
        String extension = name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
        BufferedImage input;
        if (extension.equals("jpg") || extension.equals("jpeg")) {
            input = ImageIO.read(source.toFile());
            if (input == null) throw new IOException("Cannot decode JPEG: " + name);
            input = orient(input, jpegOrientation(source));
        } else {
            input = RawDecoder.decode(decoder, source, autoWhiteBalance);
        }
        int width = input.getWidth(), height = input.getHeight();
        if ((long) width * height > 150_000_000L) throw new IOException("Image is too large to process");
        if (autoWhiteBalance && (extension.equals("jpg") || extension.equals("jpeg"))) AutoWhiteBalance.apply(input);
        String comment = "Darkroom film=" + stock.id.replaceAll("[^A-Za-z0-9_.-]", "_")
            + "; name=" + stock.name.replaceAll("[\\p{Cntrl};]", " ") + "; revision=" + stock.profileRevision
            + "; highlightTone=" + settings.highlightTone + "; shadowTone=" + settings.shadowTone
            + "; grain=" + settings.grain + "; detail=" + settings.detail + "; halation=" + settings.halation
            + "; contrast=" + settings.contrast + "; saturation=" + settings.saturation
            + "; highlightRolloff=" + settings.highlightRolloff + "; size=" + width + "x" + height;
        if (autoWhiteBalance) comment += "; autoWhiteBalance=true";
        byte[] exif = extension.equals("jpg") || extension.equals("jpeg")
            ? DesktopExif.create(source.toFile(), comment, width, height) : null;
        FilmLook look = new FilmLook(stock, settings,
            (name + "-" + stock.id).hashCode(), width, height);
        if (look.wantsGlow()) {
            int sample = 1;
            int longSide = Math.max(width, height);
            while (longSide / sample > 800) sample *= 2;
            int gw = (width + sample - 1) / sample, gh = (height + sample - 1) / sample;
            int[] glow = new int[gw * gh];
            for (int y = 0; y < gh; y++) for (int x = 0; x < gw; x++)
                glow[y * gw + x] = input.getRGB(Math.min(x * sample, width - 1), Math.min(y * sample, height - 1));
            look.setGlow(glow, gw, gh);
        }
        BufferedImage output = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        int stripRows = Math.max(8, Math.min(32, 100000 / width)) & ~1;
        int margin = look.margin();
        for (int y = 0; y < height; y += stripRows) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedException("Cancelled");
            int rows = Math.min(stripRows, height - y), top = Math.max(0, y - margin);
            int bottom = Math.min(height, y + rows + margin);
            int[] in = input.getRGB(0, top, width, bottom - top, null, 0, width);
            int[] out = new int[width * rows];
            look.process(in, width, bottom - top, y - top, rows, out, y);
            output.setRGB(0, y, width, rows, out, 0, width);
        }
        String stem = name.substring(0, name.lastIndexOf('.')) + "-" + stock.id;
        for (int n = 0; n < 100000; n++) {
            Path target = outputDir.resolve(stem + (n == 0 ? "" : "-" + n) + ".jpg");
            OutputStream created;
            try {
                created = Files.newOutputStream(target, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
            } catch (java.nio.file.FileAlreadyExistsException exists) {
                continue;
            }
            try {
                try (OutputStream stream = created) {
                    ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
                    try (ImageOutputStream imageStream = ImageIO.createImageOutputStream(new JpegMetadataStream(stream, exif, comment))) {
                        writer.setOutput(imageStream);
                        ImageWriteParam params = writer.getDefaultWriteParam();
                        params.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
                        params.setCompressionQuality(0.92f);
                        writer.write(null, new IIOImage(output, null, null), params);
                    } finally { writer.dispose(); }
                }
                return target;
            } catch (IOException | RuntimeException | Error e) {
                try { Files.deleteIfExists(target); } catch (IOException cleanup) { e.addSuppressed(cleanup); }
                throw e;
            }
        }
        throw new IOException("No free output filename for " + name);
    }

    static final class PreviewImages {
        final BufferedImage original;
        final BufferedImage developed;
        PreviewImages(BufferedImage original, BufferedImage developed) {
            this.original = original;
            this.developed = developed;
        }
    }

    /**
     * Render a screen-sized preview using the same FilmLook engine and settings as export.
     * The source is downscaled only for preview, so the UI stays responsive with A7 files.
     */
    static PreviewImages preview(Path source, FilmStock stock, DevelopSettings settings,
            Path decoder, boolean autoWhiteBalance, int maxSide) throws IOException, InterruptedException {
        if (!Files.isRegularFile(source)) throw new IOException("Cannot read photo: " + source);
        String name = source.getFileName().toString();
        String extension = name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
        BufferedImage decoded;
        if (extension.equals("jpg") || extension.equals("jpeg")) {
            decoded = ImageIO.read(source.toFile());
            if (decoded == null) throw new IOException("Cannot decode JPEG: " + name);
            decoded = orient(decoded, jpegOrientation(source));
        } else {
            decoded = RawDecoder.decode(decoder, source, autoWhiteBalance);
        }
        if (autoWhiteBalance && (extension.equals("jpg") || extension.equals("jpeg"))) {
            AutoWhiteBalance.apply(decoded);
        }
        BufferedImage original = fitPreview(decoded, maxSide);
        if (original != decoded) decoded.flush();

        int width = original.getWidth(), height = original.getHeight();
        int[] allPixels = original.getRGB(0, 0, width, height, null, 0, width);
        int seed = (name + "-" + stock.id).hashCode();
        FilmLook look = new FilmLook(stock, settings, seed, width, height);
        if (look.wantsGlow()) {
            int sample = 1;
            while (Math.max(width, height) / sample > 800) sample <<= 1;
            int glowWidth = (width + sample - 1) / sample;
            int glowHeight = (height + sample - 1) / sample;
            int[] glow = new int[glowWidth * glowHeight];
            for (int y = 0; y < glowHeight; y++) {
                int sy = Math.min(y * sample, height - 1);
                for (int x = 0; x < glowWidth; x++) {
                    glow[y * glowWidth + x] = allPixels[sy * width + Math.min(x * sample, width - 1)];
                }
            }
            look.setGlow(glow, glowWidth, glowHeight);
        }

        BufferedImage developed = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        int stripRows = Math.max(8, Math.min(32, 100000 / Math.max(1, width))) & ~1;
        int margin = look.margin();
        for (int y = 0; y < height; y += stripRows) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedException("Preview cancelled");
            int rows = Math.min(stripRows, height - y);
            int top = Math.max(0, y - margin);
            int bottom = Math.min(height, y + rows + margin);
            int[] input = new int[width * (bottom - top)];
            System.arraycopy(allPixels, top * width, input, 0, input.length);
            int[] output = new int[width * rows];
            look.process(input, width, bottom - top, y - top, rows, output, y);
            developed.setRGB(0, y, width, rows, output, 0, width);
        }
        return new PreviewImages(original, developed);
    }

    private static BufferedImage fitPreview(BufferedImage source, int maxSide) {
        int width = source.getWidth(), height = source.getHeight();
        int longest = Math.max(width, height);
        if (longest <= maxSide) return source;
        double scale = maxSide / (double) longest;
        int targetWidth = Math.max(1, (int) Math.round(width * scale));
        int targetHeight = Math.max(1, (int) Math.round(height * scale));
        BufferedImage target = new BufferedImage(targetWidth, targetHeight, BufferedImage.TYPE_INT_RGB);
        java.awt.Graphics2D graphics = target.createGraphics();
        try {
            graphics.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION,
                java.awt.RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            graphics.setRenderingHint(java.awt.RenderingHints.KEY_RENDERING,
                java.awt.RenderingHints.VALUE_RENDER_QUALITY);
            graphics.drawImage(source, 0, 0, targetWidth, targetHeight, null);
        } finally {
            graphics.dispose();
        }
        return target;
    }

    private static int jpegOrientation(Path path) throws IOException {
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(Files.newInputStream(path)))) {
            if (in.readUnsignedShort() != 0xffd8) return 1;
            while (true) {
                int marker;
                do { marker = in.readUnsignedByte(); } while (marker != 0xff);
                do { marker = in.readUnsignedByte(); } while (marker == 0xff);
                if (marker == 0xda || marker == 0xd9) return 1;
                int length = in.readUnsignedShort() - 2;
                if (length < 0) return 1;
                byte[] bytes = new byte[length];
                in.readFully(bytes);
                if (marker == 0xe1 && length >= 14 && bytes[0] == 'E' && bytes[1] == 'x' &&
                        bytes[2] == 'i' && bytes[3] == 'f' && bytes[4] == 0 && bytes[5] == 0) {
                    int offset = 6;
                    boolean le = bytes[offset] == 'I' && bytes[offset + 1] == 'I';
                    boolean be = bytes[offset] == 'M' && bytes[offset + 1] == 'M';
                    if (!le && !be) return 1;
                    if (u16(bytes, offset + 2, le) != 42) return 1;
                    long ifd = offset + u32(bytes, offset + 4, le);
                    if (ifd < 0 || ifd + 2 > length) return 1;
                    int count = u16(bytes, (int) ifd, le);
                    for (int i = 0; i < count; i++) {
                        long pos = ifd + 2L + i * 12L;
                        if (pos + 12 > length) return 1;
                        int p = (int) pos;
                        if (u16(bytes, p, le) == 0x112 && u16(bytes, p + 2, le) == 3 && u32(bytes, p + 4, le) == 1) {
                            int result = u16(bytes, p + 8, le);
                            return result >= 1 && result <= 8 ? result : 1;
                        }
                    }
                    return 1;
                }
            }
        } catch (java.io.EOFException e) {
            return 1;
        }
    }

    private static int u16(byte[] b, int p, boolean le) {
        return le ? (b[p] & 255) | ((b[p + 1] & 255) << 8) : ((b[p] & 255) << 8) | (b[p + 1] & 255);
    }
    private static long u32(byte[] b, int p, boolean le) {
        return le ? ((long) u16(b, p, true) | ((long) u16(b, p + 2, true) << 16))
                  : ((long) u16(b, p, false) << 16) | u16(b, p + 2, false);
    }

    private static BufferedImage orient(BufferedImage image, int orientation) {
        if (orientation == 1) return image;
        int w = image.getWidth(), h = image.getHeight();
        boolean swap = orientation >= 5;
        BufferedImage result = new BufferedImage(swap ? h : w, swap ? w : h, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            int dx = x, dy = y;
            switch (orientation) {
                case 2: dx = w - 1 - x; break;
                case 3: dx = w - 1 - x; dy = h - 1 - y; break;
                case 4: dy = h - 1 - y; break;
                case 5: dx = y; dy = x; break;
                case 6: dx = h - 1 - y; dy = x; break;
                case 7: dx = h - 1 - y; dy = w - 1 - x; break;
                case 8: dx = y; dy = w - 1 - x; break;
                default: break;
            }
            result.setRGB(dx, dy, image.getRGB(x, y));
        }
        return result;
    }
}
