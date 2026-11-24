/* Darkroom - GPL-2.0-or-later. */
package org.darkroom;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Adapts the shared camera EXIF block to the desktop's already-rotated pixels. */
public final class DesktopExif {
    public static byte[] create(File source, String comment, int width, int height) throws IOException {
        byte[] exif = JpegExif.create(source, comment, width, height);
        ByteBuffer data = ByteBuffer.wrap(exif);
        data.order(exif[6] == 'I' ? ByteOrder.LITTLE_ENDIAN : ByteOrder.BIG_ENDIAN);
        int ifd = 6 + data.getInt(10);
        int count = data.getShort(ifd) & 0xffff;
        for (int i = 0; i < count; i++) {
            int entry = ifd + 2 + i * 12;
            if ((data.getShort(entry) & 0xffff) == 0x0112) {
                data.putShort(entry + 2, (short) 3);
                data.putInt(entry + 4, 1);
                data.putInt(entry + 8, 0);
                data.putShort(entry + 8, (short) 1);
                break;
            }
        }
        return exif;
    }

    private DesktopExif() { }
}
