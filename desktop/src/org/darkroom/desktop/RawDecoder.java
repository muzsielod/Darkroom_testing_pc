/* Darkroom - GPL-2.0-or-later. */
package org.darkroom.desktop;

import java.awt.image.BufferedImage;
import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

final class RawDecoder {
    static BufferedImage decode(Path executable, Path source) throws IOException, InterruptedException {
        return decode(executable, source, false);
    }

    static BufferedImage decode(Path executable, Path source, boolean autoWhiteBalance) throws IOException, InterruptedException {
        if (!Files.isRegularFile(executable))
            throw new IOException("RAW decoder not found: " + executable + ". Select dcraw.exe in the app.");
        Process process = new ProcessBuilder(executable.toString(), "-c", autoWhiteBalance ? "-a" : "-w",
            source.toAbsolutePath().toString()).start();
        ByteArrayOutputStream errors = new ByteArrayOutputStream();
        Thread reader = new Thread(() -> {
            try (InputStream in = process.getErrorStream()) {
                byte[] buffer = new byte[4096];
                int n;
                while ((n = in.read(buffer)) != -1) {
                    if (errors.size() < 32768) errors.write(buffer, 0, Math.min(n, 32768 - errors.size()));
                }
            } catch (IOException ignored) { }
        }, "raw-decoder-errors");
        reader.setDaemon(true);
        reader.start();
        BufferedImage image;
        try (InputStream in = new BufferedInputStream(process.getInputStream(), 65536)) {
            image = readPpm(in);
            if (in.read() != -1) throw new IOException("Unexpected trailing data in RAW decoder output");
            int status = process.waitFor();
            reader.join();
            if (status != 0) throw new IOException("RAW decoding failed: " + errors.toString("UTF-8").trim());
        } catch (IOException ex) {
            process.destroyForcibly();
            process.waitFor(5, TimeUnit.SECONDS);
            reader.join(5000);
            String detail = errors.toString("UTF-8").trim();
            throw new IOException("RAW decoding failed for " + source.getFileName() + ": " +
                (detail.isEmpty() ? ex.getMessage() : detail), ex);
        } finally {
            if (process.isAlive()) process.destroyForcibly();
        }
        return image;
    }

    static BufferedImage readPpm(InputStream in) throws IOException {
        if (!"P6".equals(token(in))) throw new IOException("Decoder did not produce RGB PPM data");
        int width, height, max;
        try {
            width = Integer.parseInt(token(in));
            height = Integer.parseInt(token(in));
            max = Integer.parseInt(token(in));
        } catch (NumberFormatException e) {
            throw new IOException("Invalid RAW decoder image dimensions", e);
        }
        if (width <= 0 || height <= 0 || (long) width * height > 150_000_000L || max != 255)
            throw new IOException("Unsupported RAW decoder image dimensions or bit depth");
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        int[] row = new int[width];
        byte[] bytes = new byte[width * 3];
        for (int y = 0; y < height; y++) {
            int count = 0;
            while (count < bytes.length) {
                int n = in.read(bytes, count, bytes.length - count);
                if (n < 0) throw new EOFException("Incomplete RAW decoder output");
                count += n;
            }
            for (int x = 0; x < width; x++) {
                int i = x * 3;
                row[x] = 0xff000000 | (bytes[i] & 255) << 16 | (bytes[i + 1] & 255) << 8 | (bytes[i + 2] & 255);
            }
            image.setRGB(0, y, width, 1, row, 0, width);
        }
        return image;
    }

    private static String token(InputStream in) throws IOException {
        StringBuilder text = new StringBuilder();
        int c;
        do {
            c = in.read();
            if (c == '#') while (c != '\n' && c != -1) c = in.read();
        } while (c != -1 && Character.isWhitespace((char) c));
        while (c != -1 && !Character.isWhitespace((char) c)) {
            if (text.length() >= 64) throw new IOException("Invalid RAW decoder header");
            text.append((char) c);
            c = in.read();
        }
        if (text.length() == 0 || c == -1) throw new EOFException("Incomplete RAW decoder header");
        return text.toString();
    }
}
