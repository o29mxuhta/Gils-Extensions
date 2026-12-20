package il.kavext.media;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/** Minimal protobuf wire format writer and reader for the sign-in messages. */
final class Proto {
    private Proto() { }

    static final class Writer {
        private final ByteArrayOutputStream out = new ByteArrayOutputStream();

        Writer varint(int field, long value) { tag(field, 0); writeVarint(value); return this; }
        Writer bool(int field, boolean value) { return varint(field, value ? 1 : 0); }

        Writer bytes(int field, byte[] value) {
            tag(field, 2); writeVarint(value.length); out.write(value, 0, value.length); return this;
        }

        Writer string(int field, String value) {
            return bytes(field, value.getBytes(StandardCharsets.UTF_8));
        }

        Writer message(int field, Writer value) { return bytes(field, value.toByteArray()); }

        byte[] toByteArray() { return out.toByteArray(); }

        private void tag(int field, int wireType) { writeVarint(((long) field << 3) | wireType); }

        private void writeVarint(long value) {
            while ((value & ~0x7FL) != 0) {
                out.write((int) ((value & 0x7F) | 0x80));
                value >>>= 7;
            }
            out.write((int) value);
        }
    }

    static final class Reader {
        private final byte[] data;
        private int pos;

        Reader(byte[] data) { this.data = data; }

        boolean more() { return pos < data.length; }
        int position() { return pos; }
        int tag() { return (int) readVarint(); }
        static int field(int tag) { return tag >>> 3; }
        static int wire(int tag) { return tag & 7; }

        long readVarint() {
            long result = 0;
            int shift = 0;
            while (true) {
                if (pos >= data.length)
                    throw new IllegalArgumentException("varint past end at " + pos + "/" + data.length);
                int b = data[pos++] & 0xFF;
                result |= (long) (b & 0x7F) << shift;
                if ((b & 0x80) == 0) return result;
                shift += 7;
                if (shift >= 64)
                    throw new IllegalArgumentException("varint too long at " + pos);
            }
        }

        int int32() { return (int) readVarint(); }
        boolean bool() { return readVarint() != 0; }

        byte[] bytes() {
            int len = (int) readVarint();
            if (len < 0 || pos + len > data.length)
                throw new IllegalArgumentException("length " + len + " past end at " + pos + "/" + data.length);
            byte[] out = Arrays.copyOfRange(data, pos, pos + len);
            pos += len;
            return out;
        }

        void skip(int wireType) {
            switch (wireType) {
                case 0: readVarint(); break;
                case 1: pos += 8; break;
                case 2: pos += (int) readVarint(); break;
                case 5: pos += 4; break;
                default: throw new IllegalArgumentException("wire type " + wireType + " at " + pos);
            }
            if (pos > data.length)
                throw new IllegalArgumentException("skip past end at " + pos + "/" + data.length);
        }
    }
}
