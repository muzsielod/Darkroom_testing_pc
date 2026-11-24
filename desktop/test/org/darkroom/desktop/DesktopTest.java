/* Darkroom - GPL-2.0-or-later. */
package org.darkroom.desktop;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import javax.imageio.ImageIO;
import org.darkroom.DevelopSettings;
import org.darkroom.FilmStock;

public class DesktopTest {
    private static void check(boolean value, String message) { if (!value) throw new AssertionError(message); }
    public static void main(String[] args) throws Exception {
        FilmEngineTest.run();
        List<FilmStock> films = Profiles.load(null);
        List<String> expectedIds = Arrays.asList("acros100ii", "apx100", "cine400d", "cine800t", "colorplus200",
            "delta3200", "ektar100", "fp4plus125", "fullspectrum", "gold200", "hp5plus400", "ir665", "ir720", "ir850", "kodachrome64", "lomo800",
            "plusx125", "portra160", "portra400", "portra800", "pro400h", "provia100f", "superia400", "tmax400",
            "trix400", "ultramax400", "velvia50", "vision250d", "vista100", "vista200");
        check(films.size() == expectedIds.size(), "30 built-in profiles");
        for (String id : expectedIds) {
            check(films.stream().anyMatch(f -> f.id.equals(id)), "missing built-in profile: " + id);
        }
        FilmStock hp5 = films.stream().filter(f -> f.id.equals("hp5plus400")).findFirst()
            .orElseThrow(() -> new AssertionError("HP5 Plus 400 missing"));
        FilmStock ultramax = films.stream().filter(f -> f.id.equals("ultramax400")).findFirst()
            .orElseThrow(() -> new AssertionError("UltraMax 400 missing"));
        check(hp5.name.equals("Ilford HP5 Plus 400") && hp5.bw, "HP5 Plus is monochrome");
        check(ultramax.name.equals("Kodak UltraMax 400") && !ultramax.bw, "UltraMax is color");
        FilmStock ir850 = films.stream().filter(f -> f.id.equals("ir850")).findFirst()
            .orElseThrow(() -> new AssertionError("IR 830-850 profile missing"));
        check(ir850.spectral && ir850.bw, "IR 830-850 is spectral monochrome");
        check(films.stream().filter(f -> f.spectral).count() == 4, "four spectral profiles loaded");
        Path temp = Files.createTempDirectory("darkroom-test-");
        try {
            WhiteBalanceTest.run(temp);
            Path custom = Files.createDirectory(temp.resolve("custom"));
            Files.write(custom.resolve("gold200.film"), "name=Custom Gold\ncontrast=1.5\n".getBytes(StandardCharsets.US_ASCII));
            List<FilmStock> overridden = Profiles.load(custom);
            check(overridden.size() == films.size(), "override keeps film count");
            check(overridden.stream().anyMatch(f -> f.id.equals("gold200") && f.name.equals("Custom Gold") && f.contrast == 1.5),
                "camera-format custom film overrides built-in");
            Files.write(custom.resolve("alpha-b.film"), "name=alpha\norder=1\n".getBytes(StandardCharsets.US_ASCII));
            Files.write(custom.resolve("alpha-a.film"), "name=alpha\norder=999\n".getBytes(StandardCharsets.US_ASCII));
            Files.write(custom.resolve("upper.film"), "name=Alpha\norder=999\n".getBytes(StandardCharsets.US_ASCII));
            List<FilmStock> sorted = Profiles.load(custom);
            List<String> alphaIds = new java.util.ArrayList<>();
            for (FilmStock stock : sorted) if (stock.name.equalsIgnoreCase("alpha")) alphaIds.add(stock.id);
            check(alphaIds.equals(Arrays.asList("upper", "alpha-a", "alpha-b")),
                "case-insensitive sorting and deterministic name/ID ties");
            for (int i = 1; i < sorted.size(); i++) {
                check(String.CASE_INSENSITIVE_ORDER.compare(sorted.get(i - 1).name, sorted.get(i).name) <= 0,
                    "built-in and custom films sorted together");
            }
            Files.write(custom.resolve("bad.film"), "highlightRolloff=101\n".getBytes(StandardCharsets.US_ASCII));
            try { Profiles.load(custom); throw new AssertionError("invalid film accepted"); }
            catch (IOException expected) { check(expected.getMessage().contains("bad.film"), "invalid film error"); }
            byte[] ppm = new byte[] { 'P','6','\n','2',' ','1','\n','2','5','5','\n', 1,2,3, 4,5,6 };
            BufferedImage decoded = RawDecoder.readPpm(new ByteArrayInputStream(ppm));
            check(decoded.getWidth() == 2 && (decoded.getRGB(1, 0) & 0xffffff) == 0x040506, "PPM decode");
            try { RawDecoder.readPpm(new ByteArrayInputStream(Arrays.copyOf(ppm, 12))); throw new AssertionError("truncated raw accepted"); }
            catch (IOException expected) { }
            BufferedImage photo = new BufferedImage(80, 60, BufferedImage.TYPE_INT_RGB);
            for (int y = 0; y < 60; y++) for (int x = 0; x < 80; x++) photo.setRGB(x, y, (x * 3 << 16) | (y * 4 << 8) | 50);
            Path input = temp.resolve("sample.jpg");
            ImageIO.write(photo, "jpeg", input.toFile());
            byte[] original = Files.readAllBytes(input);
            FilmStock previewStock = films.stream().filter(f -> f.id.equals("ultramax400")).findFirst().orElseThrow();
            Processor.PreviewImages preview = Processor.preview(input, previewStock,
                DevelopSettings.forStock(previewStock), temp.resolve("missing.exe"), false, 120);
            check(preview.original.getWidth() == 80 && preview.original.getHeight() == 60,
                "small JPEG preview retains source dimensions");
            check(preview.developed.getWidth() == 80 && preview.developed.getHeight() == 60,
                "film preview keeps original preview geometry");
            check(preview.original.getRGB(40, 30) != preview.developed.getRGB(40, 30),
                "preview applies selected film look");
            for (FilmStock film : films) {
                Path result = Processor.develop(input, film, DevelopSettings.forStock(film), temp, temp.resolve("missing.exe"));
                BufferedImage img = ImageIO.read(result.toFile());
                check(img != null && img.getWidth() == 80 && img.getHeight() == 60, "full-resolution JPEG output");
                if (film.id.equals("hp5plus400") || film.id.equals("ultramax400") || film.id.equals("ir850")) {
                    int pixel = img.getRGB(40, 30);
                    int r = (pixel >>> 16) & 255, g = (pixel >>> 8) & 255, b = pixel & 255;
                    if (film.bw) check(Math.abs(r - g) <= 2 && Math.abs(g - b) <= 2, film.id + " output is monochrome");
                    else check(Math.abs(r - g) > 5 || Math.abs(g - b) > 5, "UltraMax output retains color");
                }
            }
            FilmStock film = films.get(0);
            DevelopSettings altered = DevelopSettings.forStock(film);
            altered.grain = 100;
            altered.contrast = 0;
            check(Arrays.equals(FilmSettings.values(altered), FilmSettings.values(FilmSettings.copy(altered))), "settings copied");
            try { FilmSettings.from(new int[] {0, 0, 0, 0, 0, 0, 0, 101}); throw new AssertionError("invalid setting accepted"); }
            catch (IllegalArgumentException expected) { }
            Path result = Processor.develop(input, film, altered, temp, temp.resolve("missing.exe"));
            check(result.getFileName().toString().contains("-1.jpg"), "existing output preserved");
            check(!Arrays.equals(Files.readAllBytes(temp.resolve("sample-" + film.id + ".jpg")), Files.readAllBytes(result)),
                "custom settings change developed image");
            check(Arrays.equals(original, Files.readAllBytes(input)), "input unchanged");
            byte[] exif = {
                (byte) 0xff, (byte) 0xe1, 0, 34, 'E', 'x', 'i', 'f', 0, 0,
                'I', 'I', 42, 0, 8, 0, 0, 0, 1, 0,
                0x12, 0x01, 3, 0, 1, 0, 0, 0, 6, 0, 0, 0, 0, 0, 0, 0
            };
            ByteArrayOutputStream rotated = new ByteArrayOutputStream();
            rotated.write(original, 0, 2);
            rotated.write(exif);
            rotated.write(original, 2, original.length - 2);
            Path portrait = temp.resolve("portrait.jpg");
            Files.write(portrait, rotated.toByteArray());
            Path developedPortrait = Processor.develop(portrait, film, DevelopSettings.forStock(film), temp, temp.resolve("missing.exe"));
            BufferedImage upright = ImageIO.read(developedPortrait.toFile());
            check(upright.getWidth() == 60 && upright.getHeight() == 80, "JPEG EXIF rotation");
            java.lang.reflect.Method orientation = Processor.class.getDeclaredMethod("jpegOrientation", Path.class);
            orientation.setAccessible(true);
            check(((Integer) orientation.invoke(null, developedPortrait)) == 1, "output orientation normalized");
            String metadata = new String(Files.readAllBytes(developedPortrait), StandardCharsets.ISO_8859_1);
            check(metadata.contains("Exif\0\0") && metadata.contains("Darkroom film=" + film.id)
                && metadata.contains("; size=60x80"), "EXIF and film metadata included");
            MetadataTest.run(temp, film);
            Path invalid = temp.resolve("invalid.arw");
            Files.write(invalid, new byte[] {1, 2, 3});
            try { Processor.develop(invalid, film, DevelopSettings.forStock(film), temp, temp.resolve("missing.exe")); throw new AssertionError("missing decoder accepted"); }
            catch (IOException expected) { check(expected.getMessage().contains("decoder"), "missing decoder error"); }
            if (args.length == 2) {
                Path raw = temp.resolve("T\u00e9st Sony.ARW"), decoder = Path.of(args[1]);
                Files.copy(Path.of(args[0]), raw);
                byte[] before = java.security.MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(raw));
                BufferedImage rawImage = RawDecoder.decode(decoder, raw);
                check(rawImage.getWidth() == 6024 && rawImage.getHeight() == 4024, "Sony A7 full sensor resolution");
                int rawPixel = rawImage.getRGB(3012, 2012);
                rawImage = null;
                BufferedImage autoRaw = RawDecoder.decode(decoder, raw, true);
                check(autoRaw.getWidth() == 6024 && autoRaw.getHeight() == 4024, "auto white balance RAW resolution");
                check(autoRaw.getRGB(3012, 2012) != rawPixel, "RAW auto white balance changes decoded output");
                autoRaw = null;
                Path developed = Processor.develop(raw, film, DevelopSettings.forStock(film), temp, decoder);
                BufferedImage resultImage = ImageIO.read(developed.toFile());
                check(resultImage.getWidth() == 6024 && resultImage.getHeight() == 4024, "Sony RAW developed resolution");
                String rawMetadata = new String(Files.readAllBytes(developed), StandardCharsets.ISO_8859_1);
                check(rawMetadata.contains("Darkroom film=" + film.id), "RAW output records film settings");
                Path autoDeveloped = Processor.develop(raw, film, DevelopSettings.forStock(film), temp, decoder, true);
                check(ImageIO.read(autoDeveloped.toFile()).getWidth() == 6024, "auto white balance RAW developed");
                check(new String(Files.readAllBytes(autoDeveloped), StandardCharsets.ISO_8859_1)
                    .contains("autoWhiteBalance=true"), "RAW auto white balance recorded");
                check(Arrays.equals(before, java.security.MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(raw))),
                    "RAW input unchanged");
                try { RawDecoder.decode(decoder, invalid); throw new AssertionError("invalid RAW accepted"); }
                catch (IOException expected) { check(expected.getMessage().contains("RAW decoding failed"), "decoder failure surfaced"); }
            }
            System.out.println("Desktop tests passed.");
        } finally {
            try (java.util.stream.Stream<Path> paths = Files.walk(temp)) {
                paths.sorted(java.util.Comparator.reverseOrder()).forEach(p -> {
                    try { Files.delete(p); } catch (IOException e) { throw new RuntimeException(e); }
                });
            }
        }
    }
}
