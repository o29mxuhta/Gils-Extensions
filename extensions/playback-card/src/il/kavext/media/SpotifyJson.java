package il.kavext.media;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Minimal strict JSON reader for bounded API responses. Pure Java so the parser is unit-testable without Android. */
final class SpotifyJson {
    private static final int MAX_LENGTH = 128 * 1024;
    private static final int MAX_DEPTH = 32;

    static Object parse(String text) { return parse(text, MAX_LENGTH); }

    static Object parse(String text, int maxLength) {
        if (text == null || text.length() > maxLength) throw new IllegalArgumentException();
        Parser p = new Parser(text);
        Object value = p.value(0);
        p.ws();
        if (!p.end()) throw new IllegalArgumentException();
        return value;
    }

    @SuppressWarnings("unchecked") static Map<String, Object> object(Object value) {
        return value instanceof Map ? (Map<String, Object>) value : null;
    }

    @SuppressWarnings("unchecked") static List<Object> list(Object value) {
        return value instanceof List ? (List<Object>) value : null;
    }

    static String string(Object value) { return value instanceof String ? (String) value : null; }

    static long number(Object value, long min, long max) {
        if (!(value instanceof Double)) return -1;
        double d = (Double) value;
        if (Double.isNaN(d) || d < min || d > max || d != Math.floor(d)) return -1;
        return (long) d;
    }

    private static final class Parser {
        private final String s;
        private int i;

        Parser(String s) { this.s = s; }
        boolean end() { return i == s.length(); }

        void ws() {
            while (i < s.length()) {
                char c = s.charAt(i);
                if (c != ' ' && c != '\t' && c != '\n' && c != '\r') break;
                i++;
            }
        }

        Object value(int depth) {
            if (depth > MAX_DEPTH) throw new IllegalArgumentException();
            ws();
            if (end()) throw new IllegalArgumentException();
            char c = s.charAt(i);
            switch (c) {
                case '{': return objectValue(depth);
                case '[': return listValue(depth);
                case '"': return stringValue();
                case 't': literal("true"); return Boolean.TRUE;
                case 'f': literal("false"); return Boolean.FALSE;
                case 'n': literal("null"); return null;
                default: return numberValue();
            }
        }

        private void literal(String word) {
            if (!s.regionMatches(i, word, 0, word.length())) throw new IllegalArgumentException();
            i += word.length();
        }

        private Map<String, Object> objectValue(int depth) {
            Map<String, Object> out = new LinkedHashMap<>();
            i++;
            ws();
            if (!end() && s.charAt(i) == '}') { i++; return out; }
            while (true) {
                ws();
                if (end() || s.charAt(i) != '"') throw new IllegalArgumentException();
                String key = stringValue();
                ws();
                if (end() || s.charAt(i) != ':') throw new IllegalArgumentException();
                i++;
                out.put(key, value(depth + 1));
                ws();
                if (end()) throw new IllegalArgumentException();
                char c = s.charAt(i++);
                if (c == '}') return out;
                if (c != ',') throw new IllegalArgumentException();
            }
        }

        private List<Object> listValue(int depth) {
            List<Object> out = new ArrayList<>();
            i++;
            ws();
            if (!end() && s.charAt(i) == ']') { i++; return out; }
            while (true) {
                out.add(value(depth + 1));
                ws();
                if (end()) throw new IllegalArgumentException();
                char c = s.charAt(i++);
                if (c == ']') return out;
                if (c != ',') throw new IllegalArgumentException();
            }
        }

        private String stringValue() {
            StringBuilder out = new StringBuilder();
            i++;
            while (true) {
                if (end()) throw new IllegalArgumentException();
                char c = s.charAt(i++);
                if (c == '"') return out.toString();
                if (c == '\\') {
                    if (end()) throw new IllegalArgumentException();
                    char esc = s.charAt(i++);
                    switch (esc) {
                        case '"': out.append('"'); break;
                        case '\\': out.append('\\'); break;
                        case '/': out.append('/'); break;
                        case 'b': out.append('\b'); break;
                        case 'f': out.append('\f'); break;
                        case 'n': out.append('\n'); break;
                        case 'r': out.append('\r'); break;
                        case 't': out.append('\t'); break;
                        case 'u':
                            if (i + 4 > s.length()) throw new IllegalArgumentException();
                            int cp = hex(i);
                            i += 4;
                            if (Character.isHighSurrogate((char) cp) && i + 6 <= s.length()
                                    && s.charAt(i) == '\\' && s.charAt(i + 1) == 'u') {
                                int low = hex(i + 2);
                                if (Character.isLowSurrogate((char) low)) {
                                    i += 6;
                                    out.appendCodePoint(Character.toCodePoint((char) cp, (char) low));
                                    break;
                                }
                            }
                            out.append((char) cp);
                            break;
                        default: throw new IllegalArgumentException();
                    }
                } else {
                    if (c < 0x20) throw new IllegalArgumentException();
                    out.append(c);
                }
            }
        }

        private int hex(int start) {
            int value = 0;
            for (int j = start; j < start + 4; j++) {
                char c = s.charAt(j);
                int digit = c >= '0' && c <= '9' ? c - '0'
                    : c >= 'a' && c <= 'f' ? c - 'a' + 10
                    : c >= 'A' && c <= 'F' ? c - 'A' + 10 : -1;
                if (digit < 0) throw new IllegalArgumentException();
                value = value * 16 + digit;
            }
            return value;
        }

        private Object numberValue() {
            int start = i;
            if (!end() && s.charAt(i) == '-') i++;
            while (!end()) {
                char c = s.charAt(i);
                if ((c >= '0' && c <= '9') || c == '.' || c == 'e' || c == 'E' || c == '+' || c == '-') i++;
                else break;
            }
            if (i == start) throw new IllegalArgumentException();
            try {
                return Double.parseDouble(s.substring(start, i));
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException();
            }
        }
    }
}
