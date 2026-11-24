/* Darkroom - GPL-2.0-or-later. */
package org.darkroom.desktop;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.imageio.ImageIO;
import org.darkroom.DevelopSettings;
import org.darkroom.FilmStock;

final class MetadataTest {
    static void run(Path directory, FilmStock film) throws Exception {
        ByteArrayOutputStream original = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(12, 8, BufferedImage.TYPE_INT_RGB), "jpeg", original);
        for (ByteOrder order : new ByteOrder[] {ByteOrder.LITTLE_ENDIAN, ByteOrder.BIG_ENDIAN}) {
            ByteBuffer tiff = ByteBuffer.allocate(200).order(order);
            tiff.put((byte) (order == ByteOrder.LITTLE_ENDIAN ? 'I' : 'M'));
            tiff.put((byte) (order == ByteOrder.LITTLE_ENDIAN ? 'I' : 'M'));
            tiff.putShort((short) 42).putInt(8);
            tiff.position(8); tiff.putShort((short) 4);
            entry(tiff, 0x0110, 2, 5, 134);
            tiff.putShort((short) 0x0112).putShort((short) 3).putInt(1).putShort((short) 6).putShort((short) 0);
            entry(tiff, 0x8769, 4, 1, 62); entry(tiff, 0x8825, 4, 1, 104); tiff.putInt(0);
            tiff.position(62); tiff.putShort((short) 3);
            entry(tiff, 0x829a, 5, 1, 160); entry(tiff, 0x9003, 2, 20, 140);
            entry(tiff, 0x927c, 7, 8, 192); tiff.putInt(0);
            tiff.position(104); tiff.putShort((short) 2);
            tiff.putShort((short) 1).putShort((short) 2).putInt(2).put((byte) 'N').put((byte) 0).putShort((short) 0);
            entry(tiff, 2, 5, 3, 168); tiff.putInt(0);
            tiff.position(134); tiff.put("SONY\0".getBytes(StandardCharsets.US_ASCII));
            tiff.position(140); tiff.put("2026:11:10 12:34:56\0".getBytes(StandardCharsets.US_ASCII));
            tiff.position(160); tiff.putInt(1).putInt(125);
            tiff.position(168); tiff.putInt(46).putInt(1).putInt(30).putInt(1).putInt(0).putInt(1);
            tiff.position(192); tiff.putLong(1234);

            byte[] jpeg = original.toByteArray();
            ByteArrayOutputStream source = new ByteArrayOutputStream();
            source.write(jpeg, 0, 2);
            source.write(new byte[] {(byte) 0xff, (byte) 0xe1, 0, (byte) 208, 'E', 'x', 'i', 'f', 0, 0});
            source.write(tiff.array());
            source.write(jpeg, 2, jpeg.length - 2);
            Path input = directory.resolve(order == ByteOrder.LITTLE_ENDIAN ? "little.jpg" : "big.jpg");
            Files.write(input, source.toByteArray());
            Path output = Processor.develop(input, film, DevelopSettings.forStock(film), directory, directory.resolve("missing.exe"));
            byte[] result = Files.readAllBytes(output);
            check(result[2] == (byte) 0xff && result[3] == (byte) 0xe1, "EXIF marker");
            ByteBuffer exif = ByteBuffer.wrap(result, 12, ((result[4] & 255) << 8 | result[5] & 255) - 8).slice().order(order);
            int root = exif.getInt(4);
            check(exif.getShort(find(exif, root, 0x0112) + 8) == 1, "normalized orientation");
            int model = find(exif, root, 0x0110);
            byte[] modelText = new byte[5];
            exif.position(exif.getInt(model + 8)); exif.get(modelText);
            check(new String(modelText, StandardCharsets.US_ASCII).equals("SONY\0"), "camera model");
            int photo = exif.getInt(find(exif, root, 0x8769) + 8);
            int exposure = exif.getInt(find(exif, photo, 0x829a) + 8);
            check(exif.getInt(exposure) == 1 && exif.getInt(exposure + 4) == 125, "exposure preserved");
            check(find(exif, photo, 0x927c) < 0, "maker notes removed");
            int gps = exif.getInt(find(exif, root, 0x8825) + 8);
            check(exif.get(find(exif, gps, 1) + 8) == 'N', "GPS preserved");
            check(ImageIO.read(output.toFile()).getWidth() == 8, "rotated JPEG remains decodable");
            tiff.putInt(4, 99999);
            source.reset(); source.write(jpeg, 0, 2);
            source.write(new byte[] {(byte) 0xff, (byte) 0xe1, 0, (byte) 208, 'E', 'x', 'i', 'f', 0, 0});
            source.write(tiff.array()); source.write(jpeg, 2, jpeg.length - 2);
            Path invalid = directory.resolve(order == ByteOrder.LITTLE_ENDIAN ? "bad-le.jpg" : "bad-be.jpg");
            Files.write(invalid, source.toByteArray());
            try {
                Processor.develop(invalid, film, DevelopSettings.forStock(film), directory, directory.resolve("missing.exe"));
                throw new AssertionError("invalid EXIF accepted");
            } catch (java.io.IOException expected) {
                check(expected.getMessage().contains("EXIF"), "invalid EXIF error");
            }
        }
    }

    private static void entry(ByteBuffer data, int tag, int type, int count, int value) {
        data.putShort((short) tag).putShort((short) type).putInt(count).putInt(value);
    }

    private static int find(ByteBuffer data, int directory, int tag) {
        int count = data.getShort(directory) & 0xffff;
        for (int i = 0; i < count; i++) {
            int entry = directory + 2 + i * 12;
            if ((data.getShort(entry) & 0xffff) == tag) return entry;
        }
        return -1;
    }

    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
}
