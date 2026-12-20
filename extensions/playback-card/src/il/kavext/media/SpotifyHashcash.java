package il.kavext.media;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/** librespot core/src/util.rs solve_hash_cash, ported. */
final class SpotifyHashcash {
    private static final long TIMEOUT_NS = 5_000_000_000L;

    private SpotifyHashcash() { }

    /** 16-byte suffix, or null when the five second budget runs out. */
    static byte[] solve(byte[] context, byte[] prefix, int length) {
        long deadline = System.nanoTime() + TIMEOUT_NS;
        byte[] contextHash = sha1().digest(context);
        long target = readLongBE(contextHash, 12);
        for (long counter = 0; ; counter++) {
            if (System.nanoTime() - deadline > 0) return null;
            byte[] suffix = new byte[16];
            writeLongBE(suffix, 0, target + counter);
            writeLongBE(suffix, 8, counter);
            MessageDigest md = sha1();
            md.update(prefix);
            md.update(suffix);
            long value = readLongBE(md.digest(), 12);
            if (Long.numberOfTrailingZeros(value) >= length) return suffix;
        }
    }

    /** Uppercase hex, as the client-token challenge answer expects. */
    static String hexUpper(byte[] bytes) {
        char[] out = new char[bytes.length * 2];
        final char[] digits = "0123456789ABCDEF".toCharArray();
        for (int i = 0; i < bytes.length; i++) {
            out[2 * i] = digits[(bytes[i] >> 4) & 0xF];
            out[2 * i + 1] = digits[bytes[i] & 0xF];
        }
        return new String(out);
    }

    /** Client-token challenges give the prefix as (upper) hex, not raw bytes. */
    static byte[] hexDecode(String hex) {
        if ((hex.length() & 1) != 0) throw new IllegalArgumentException();
        byte[] out = new byte[hex.length() / 2];
        for (int i = 0; i < out.length; i++) {
            int hi = Character.digit(hex.charAt(2 * i), 16);
            int lo = Character.digit(hex.charAt(2 * i + 1), 16);
            if (hi < 0 || lo < 0) throw new IllegalArgumentException();
            out[i] = (byte) ((hi << 4) | lo);
        }
        return out;
    }

    private static MessageDigest sha1() {
        try {
            return MessageDigest.getInstance("SHA-1");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static long readLongBE(byte[] b, int offset) {
        long value = 0;
        for (int i = 0; i < 8; i++) value = (value << 8) | (b[offset + i] & 0xFFL);
        return value;
    }

    private static void writeLongBE(byte[] b, int offset, long value) {
        for (int i = 7; i >= 0; i--) {
            b[offset + i] = (byte) value;
            value >>>= 8;
        }
    }
}
