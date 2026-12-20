package dev.booking.sports.shared.upload;

import java.awt.geom.AffineTransform;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Reads only the bounded APP1/IFD0 orientation field; malformed optional EXIF is ignored. */
final class JpegOrientation {
    private JpegOrientation() {}
    static int read(byte[] data) {
        if (data.length < 4 || (data[0] & 255) != 255 || (data[1] & 255) != 216) return 1;
        for (int pos = 2; pos + 4 <= data.length;) {
            if ((data[pos++] & 255) != 255) return 1;
            while (pos < data.length && (data[pos] & 255) == 255) pos++;
            if (pos + 3 > data.length) return 1;
            int marker = data[pos++] & 255;
            if (marker == 218 || marker == 217) return 1;
            int length = ((data[pos] & 255) << 8) | (data[pos + 1] & 255);
            if (length < 2 || length > data.length - pos) return 1;
            if (marker == 225 && length >= 16 && data[pos+2]=='E' && data[pos+3]=='x'
                    && data[pos+4]=='i' && data[pos+5]=='f' && data[pos+6]==0 && data[pos+7]==0) {
                ByteBuffer tiff = ByteBuffer.wrap(data, pos + 8, length - 8).slice();
                short order = tiff.getShort(0);
                if (order != 0x4949 && order != 0x4d4d) return 1;
                tiff.order(order == 0x4949 ? ByteOrder.LITTLE_ENDIAN : ByteOrder.BIG_ENDIAN);
                if (tiff.getShort(2) != 42) return 1;
                long offset = Integer.toUnsignedLong(tiff.getInt(4));
                if (offset < 8 || offset > tiff.limit() - 2) return 1;
                int entries = Short.toUnsignedInt(tiff.getShort((int) offset));
                for (long entry = offset + 2, end = entry + entries * 12L; entry < end && entry <= tiff.limit() - 12; entry += 12) {
                    int i = (int) entry;
                    if (Short.toUnsignedInt(tiff.getShort(i)) == 274 && tiff.getShort(i+2) == 3 && tiff.getInt(i+4) == 1) {
                        int value = Short.toUnsignedInt(tiff.getShort(i+8));
                        return value >= 1 && value <= 8 ? value : 1;
                    }
                }
            }
            pos += length;
        }
        return 1;
    }
    static AffineTransform transform(int orientation, int w, int h) {
        return switch (orientation) {
            case 2 -> new AffineTransform(-1,0,0,1,w,0);
            case 3 -> new AffineTransform(-1,0,0,-1,w,h);
            case 4 -> new AffineTransform(1,0,0,-1,0,h);
            case 5 -> new AffineTransform(0,1,1,0,0,0);
            case 6 -> new AffineTransform(0,1,-1,0,h,0);
            case 7 -> new AffineTransform(0,-1,-1,0,h,w);
            case 8 -> new AffineTransform(0,-1,1,0,0,w);
            default -> new AffineTransform();
        };
    }
}
