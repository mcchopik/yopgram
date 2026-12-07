// SPDX-License-Identifier: GPL-2.0-or-later
package org.telegram.messenger.plugins.yougram;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Small strict JSON codec shared by manifests, persistence and JNI. No Android dependency. */
final class PluginJson {
    static final int MAX_BYTES = 1024 * 1024;
    private static final int MAX_DEPTH = 24;
    private static final int MAX_NODES = 20000;

    private PluginJson() { }

    static String utf8(byte[] bytes) throws PluginException {
        try {
            return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException e) {
            throw new PluginException("INVALID_UTF8", "Invalid UTF-8", e);
        }
    }

    static Map<String, Object> object(byte[] bytes) throws PluginException {
        if (bytes == null || bytes.length > MAX_BYTES) throw invalid("JSON size limit exceeded");
        Parser p = new Parser(utf8(bytes));
        Object value = p.value(0);
        p.space();
        if (p.pos != p.text.length() || !(value instanceof Map)) throw invalid("Expected one JSON object");
        return map(value);
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> map(Object value) throws PluginException {
        if (!(value instanceof Map)) throw invalid("Expected an object");
        return (Map<String, Object>) value;
    }

    static String string(Map<String, ?> value, String key) throws PluginException {
        Object v = value.get(key);
        if (!(v instanceof String)) throw invalid("Expected string: " + key);
        return (String) v;
    }

    static String string(Map<String, ?> value, String key, String fallback) throws PluginException {
        return value.containsKey(key) ? string(value, key) : fallback;
    }

    static byte[] bytes(Object value) throws PluginException {
        StringBuilder out = new StringBuilder();
        write(value, out, 0, new int[1]);
        byte[] bytes = out.toString().getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_BYTES) throw invalid("JSON size limit exceeded");
        return bytes;
    }

    static Map<String, Object> of(Object... pairs) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) map.put((String) pairs[i], pairs[i + 1]);
        return map;
    }

    private static void write(Object v, StringBuilder out, int depth, int[] nodes) throws PluginException {
        if (depth > MAX_DEPTH || ++nodes[0] > MAX_NODES || out.length() > MAX_BYTES) throw invalid("JSON complexity limit exceeded");
        if (v == null) {
            out.append("null");
        } else if (v instanceof String) {
            out.append('"');
            String s = (String) v;
            for (int i = 0; i < s.length(); i++) {
                char c = s.charAt(i);
                if (c == '"' || c == '\\') out.append('\\').append(c);
                else if (c < 32) {
                    out.append("\\u00").append("0123456789abcdef".charAt(c >> 4)).append("0123456789abcdef".charAt(c & 15));
                } else if (Character.isHighSurrogate(c)) {
                    if (++i >= s.length() || !Character.isLowSurrogate(s.charAt(i))) throw invalid("Unpaired surrogate");
                    out.append(c).append(s.charAt(i));
                } else {
                    if (Character.isLowSurrogate(c)) throw invalid("Unpaired surrogate");
                    out.append(c);
                }
                if (out.length() > MAX_BYTES) throw invalid("JSON size limit exceeded");
            }
            out.append('"');
        } else if (v instanceof Boolean) {
            out.append(v);
        } else if (v instanceof Number) {
            double n = ((Number) v).doubleValue();
            if (Double.isInfinite(n) || Double.isNaN(n)) throw invalid("Non-finite number");
            String number = v.toString();
            if (!number.matches("-?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][+-]?[0-9]+)?")) throw invalid("Invalid number");
            out.append(number);
        } else if (v instanceof Map) {
            out.append('{');
            boolean first = true;
            for (Map.Entry<?, ?> item : ((Map<?, ?>) v).entrySet()) {
                if (!(item.getKey() instanceof String)) throw invalid("Object key must be a string");
                if (!first) out.append(',');
                first = false;
                write(item.getKey(), out, depth + 1, nodes);
                out.append(':');
                write(item.getValue(), out, depth + 1, nodes);
            }
            out.append('}');
        } else if (v instanceof Iterable) {
            out.append('[');
            boolean first = true;
            for (Object item : (Iterable<?>) v) {
                if (!first) out.append(',');
                first = false;
                write(item, out, depth + 1, nodes);
            }
            out.append(']');
        } else throw invalid("Unsupported JSON value");
    }

    private static PluginException invalid(String message) {
        return new PluginException("INVALID_JSON", message);
    }

    private static final class Parser {
        final String text;
        int pos;
        int nodes;

        Parser(String text) { this.text = text; }

        void space() {
            while (pos < text.length() && " \r\n\t".indexOf(text.charAt(pos)) >= 0) pos++;
        }

        boolean take(char c) {
            if (pos < text.length() && text.charAt(pos) == c) { pos++; return true; }
            return false;
        }

        void expect(char c) throws PluginException {
            if (!take(c)) throw invalid("Unexpected JSON token at " + pos);
        }

        Object value(int depth) throws PluginException {
            space();
            if (depth > MAX_DEPTH || ++nodes > MAX_NODES || pos >= text.length()) throw invalid("JSON complexity or syntax limit");
            char c = text.charAt(pos);
            if (c == '"') return quoted();
            if (take('{')) {
                Map<String, Object> out = new LinkedHashMap<>();
                space();
                if (take('}')) return out;
                do {
                    space();
                    String key = quoted();
                    if (out.containsKey(key)) throw invalid("Duplicate JSON key: " + key);
                    space();
                    expect(':');
                    out.put(key, value(depth + 1));
                    space();
                    if (take('}')) return out;
                    expect(',');
                } while (true);
            }
            if (take('[')) {
                List<Object> out = new ArrayList<>();
                space();
                if (take(']')) return out;
                do {
                    out.add(value(depth + 1));
                    space();
                    if (take(']')) return out;
                    expect(',');
                } while (true);
            }
            for (String literal : new String[]{"true", "false", "null"}) {
                if (text.startsWith(literal, pos)) {
                    pos += literal.length();
                    return literal.equals("null") ? null : literal.equals("true");
                }
            }
            int start = pos;
            while (pos < text.length() && "-+0123456789.eE".indexOf(text.charAt(pos)) >= 0) pos++;
            String n = text.substring(start, pos);
            if (n.length() > 128 || !n.matches("-?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][+-]?[0-9]+)?")) throw invalid("Invalid JSON number");
            try {
                if (n.indexOf('.') < 0 && n.indexOf('e') < 0 && n.indexOf('E') < 0) return Long.parseLong(n);
                double d = Double.parseDouble(n);
                if (Double.isInfinite(d) || Double.isNaN(d)) throw invalid("Non-finite number");
                return d;
            } catch (NumberFormatException e) { throw invalid("JSON number out of range"); }
        }

        String quoted() throws PluginException {
            expect('"');
            StringBuilder out = new StringBuilder();
            while (pos < text.length()) {
                char c = text.charAt(pos++);
                if (c == '"') {
                    String s = out.toString();
                    for (int i = 0; i < s.length(); i++) {
                        char ch = s.charAt(i);
                        if (Character.isHighSurrogate(ch)) {
                            if (++i >= s.length() || !Character.isLowSurrogate(s.charAt(i))) throw invalid("Unpaired surrogate");
                        } else if (Character.isLowSurrogate(ch)) throw invalid("Unpaired surrogate");
                    }
                    return s;
                }
                if (c < 32) throw invalid("Unescaped control character");
                if (c == '\\') {
                    if (pos == text.length()) throw invalid("Incomplete JSON escape");
                    c = text.charAt(pos++);
                    int index = "\"\\/bfnrt".indexOf(c);
                    if (index >= 0) c = "\"\\/\b\f\n\r\t".charAt(index);
                    else if (c == 'u' && pos + 4 <= text.length()) {
                        int code = 0;
                        for (int i = 0; i < 4; i++) {
                            char hex = text.charAt(pos++);
                            int digit = hex >= '0' && hex <= '9' ? hex - '0' : hex >= 'a' && hex <= 'f' ? hex - 'a' + 10
                                    : hex >= 'A' && hex <= 'F' ? hex - 'A' + 10 : -1;
                            if (digit < 0) throw invalid("Invalid Unicode escape");
                            code = code * 16 + digit;
                        }
                        c = (char) code;
                    } else throw invalid("Invalid JSON escape");
                }
                out.append(c);
            }
            throw invalid("Unterminated JSON string");
        }
    }
}
