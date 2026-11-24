/* Darkroom - GPL-2.0-or-later. */
package org.darkroom.desktop;

import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

final class JpegMetadataStream extends FilterOutputStream {
    private final byte[] exif;
    private final byte[] comment;
    private int headerBytes;

    JpegMetadataStream(OutputStream output, byte[] exif, String comment) throws IOException {
        super(output);
        this.exif = exif;
        this.comment = comment.replaceAll("[^\\x20-\\x7e]", "?").getBytes(StandardCharsets.US_ASCII);
        if ((exif != null && exif.length > 65533) || this.comment.length > 65533)
            throw new IOException("JPEG metadata is too large");
    }

    @Override public void write(int value) throws IOException {
        int b = value & 255;
        if (headerBytes < 2) {
            if ((headerBytes == 0 && b != 0xff) || (headerBytes == 1 && b != 0xd8))
                throw new IOException("JPEG encoder did not produce an SOI marker");
            out.write(b);
            if (++headerBytes == 2) {
                if (exif != null) segment(0xe1, exif);
                segment(0xfe, comment);
            }
        } else out.write(b);
    }

    @Override public void write(byte[] buffer, int offset, int length) throws IOException {
        while (length > 0 && headerBytes < 2) {
            write(buffer[offset++] & 255);
            length--;
        }
        if (length > 0) out.write(buffer, offset, length);
    }

    private void segment(int marker, byte[] data) throws IOException {
        int length = data.length + 2;
        out.write(0xff); out.write(marker); out.write(length >>> 8); out.write(length);
        out.write(data);
    }
}
