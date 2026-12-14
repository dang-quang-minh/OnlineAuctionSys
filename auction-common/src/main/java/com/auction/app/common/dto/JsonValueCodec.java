package com.auction.app.common.dto;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Bộ chuyển đổi giá trị JSON thuần Java theo chuẩn RFC-8259 (UTF-8, không phụ thuộc thư viện ngoài).
 * Kết quả xuất ra luôn nằm trên đúng một dòng (không chứa ký tự xuống dòng thô).
 */
final class JsonValueCodec {

    // Giới hạn độ sâu lồng nhau của JSON để tránh tràn ngăn xếp khi gặp gói tin độc hại.
    private static final int MAX_DEPTH = 32;

    private JsonValueCodec() {
    }

    // Chuyển một giá trị Java (Map, List, String, Number, Boolean, null) thành chuỗi JSON một dòng.
    static String write(Object value) {
        StringBuilder out = new StringBuilder(128);
        appendValue(out, value, 0);
        return out.toString();
    }

    // Phân tích chuỗi JSON thành cây giá trị Java tương ứng và chặn ký tự rác ở cuối chuỗi.
    static Object parse(String json) {
        if (json == null) {
            throw new IllegalArgumentException("Chuỗi JSON không được null.");
        }
        Parser parser = new Parser(json);
        Object value = parser.parseValue(0);
        parser.skipWhitespace();
        if (!parser.isAtEnd()) {
            throw new IllegalArgumentException(
                    "Ký tự dư thừa sau giá trị JSON tại vị trí " + parser.pos + ".");
        }
        return value;
    }

    // Ghi đệ quy từng kiểu giá trị Java ra định dạng JSON chuẩn RFC-8259.
    private static void appendValue(StringBuilder out, Object value, int depth) {
        if (depth > MAX_DEPTH) {
            throw new IllegalArgumentException("Độ sâu JSON vượt quá giới hạn cho phép.");
        }
        if (value == null) {
            out.append("null");
        } else if (value instanceof String str) {
            appendString(out, str);
        } else if (value instanceof Boolean bool) {
            out.append(bool ? "true" : "false");
        } else if (value instanceof Integer || value instanceof Long || value instanceof BigDecimal) {
            out.append(value);
        } else if (value instanceof Double num) {
            // Chuẩn JSON không chấp nhận giá trị NaN hoặc vô cực (Infinity).
            if (!Double.isFinite(num)) {
                throw new IllegalArgumentException("JSON không hỗ trợ số NaN hoặc Infinity.");
            }
            out.append(num);
        } else if (value instanceof Float num) {
            if (!Float.isFinite(num)) {
                throw new IllegalArgumentException("JSON không hỗ trợ số NaN hoặc Infinity.");
            }
            out.append(num);
        } else if (value instanceof Map<?, ?> map) {
            // Tuần tự hóa Map thành JSON object {"key":value,...}.
            out.append('{');
            boolean first = true;
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (!(entry.getKey() instanceof String key)) {
                    throw new IllegalArgumentException("Khóa JSON phải là chuỗi.");
                }
                if (!first) {
                    out.append(',');
                }
                first = false;
                appendString(out, key);
                out.append(':');
                appendValue(out, entry.getValue(), depth + 1);
            }
            out.append('}');
        } else if (value instanceof List<?> list) {
            // Tuần tự hóa List thành JSON array [item1,item2,...].
            out.append('[');
            for (int i = 0; i < list.size(); i++) {
                if (i > 0) {
                    out.append(',');
                }
                appendValue(out, list.get(i), depth + 1);
            }
            out.append(']');
        } else {
            throw new IllegalArgumentException(
                    "Không hỗ trợ tuần tự hóa kiểu dữ liệu: " + value.getClass().getName());
        }
    }

    // Escape các ký tự đặc biệt (\n, \r, \t, ", \, ký tự điều khiển) để kết quả luôn là đúng 1 dòng.
    private static void appendString(StringBuilder out, String str) {
        out.append('"');
        for (int i = 0; i < str.length(); i++) {
            char ch = str.charAt(i);
            switch (ch) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\b' -> out.append("\\b");
                case '\f' -> out.append("\\f");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (ch < 0x20) {
                        out.append(String.format("\\u%04x", (int) ch));
                    } else {
                        out.append(ch);
                    }
                }
            }
        }
        out.append('"');
    }

    // Bộ phân tích cú pháp JSON đệ quy xuống (recursive-descent parser) không dùng thư viện ngoài.
    private static final class Parser {
        private final String input;
        private int pos;

        private Parser(String input) {
            this.input = input;
        }

        private boolean isAtEnd() {
            return pos >= input.length();
        }

        // Bỏ qua các ký tự khoảng trắng hợp lệ của JSON (space, tab, CR, LF).
        private void skipWhitespace() {
            while (!isAtEnd()) {
                char ch = input.charAt(pos);
                if (ch == ' ' || ch == '\t' || ch == '\r' || ch == '\n') {
                    pos++;
                } else {
                    break;
                }
            }
        }

        // Nhận diện ký tự đầu tiên để điều phối sang hàm đọc object, array, string, literal hoặc số.
        private Object parseValue(int depth) {
            if (depth > MAX_DEPTH) {
                throw new IllegalArgumentException("Độ sâu JSON vượt quá giới hạn cho phép.");
            }
            skipWhitespace();
            if (isAtEnd()) {
                throw new IllegalArgumentException("Chuỗi JSON kết thúc đột ngột.");
            }
            char ch = input.charAt(pos);
            return switch (ch) {
                case '{' -> parseObject(depth + 1);
                case '[' -> parseArray(depth + 1);
                case '"' -> parseString();
                case 't' -> parseLiteral("true", Boolean.TRUE);
                case 'f' -> parseLiteral("false", Boolean.FALSE);
                case 'n' -> parseLiteral("null", null);
                default -> {
                    if (ch == '-' || (ch >= '0' && ch <= '9')) {
                        yield parseNumber();
                    }
                    throw new IllegalArgumentException(
                            "Ký tự JSON không hợp lệ '" + ch + "' tại vị trí " + pos + ".");
                }
            };
        }

        // Đọc JSON object {"key": value, ...} và giữ đúng thứ tự khóa bằng LinkedHashMap.
        private Map<String, Object> parseObject(int depth) {
            expect('{');
            Map<String, Object> map = new LinkedHashMap<>();
            skipWhitespace();
            if (peek('}')) {
                pos++;
                return map;
            }
            while (true) {
                skipWhitespace();
                if (!peek('"')) {
                    throw new IllegalArgumentException(
                            "Mong đợi tên trường dạng chuỗi tại vị trí " + pos + ".");
                }
                String key = parseString();
                skipWhitespace();
                expect(':');
                Object value = parseValue(depth);
                map.put(key, value);
                skipWhitespace();
                if (peek(',')) {
                    pos++;
                } else if (peek('}')) {
                    pos++;
                    return map;
                } else {
                    throw new IllegalArgumentException(
                            "Mong đợi ',' hoặc '}' trong JSON object tại vị trí " + pos + ".");
                }
            }
        }

        // Đọc JSON array [item1, item2, ...] thành danh sách Java.
        private List<Object> parseArray(int depth) {
            expect('[');
            List<Object> list = new ArrayList<>();
            skipWhitespace();
            if (peek(']')) {
                pos++;
                return list;
            }
            while (true) {
                list.add(parseValue(depth));
                skipWhitespace();
                if (peek(',')) {
                    pos++;
                } else if (peek(']')) {
                    pos++;
                    return list;
                } else {
                    throw new IllegalArgumentException(
                            "Mong đợi ',' hoặc ']' trong JSON array tại vị trí " + pos + ".");
                }
            }
        }

        // Đọc chuỗi JSON và giải mã các ký tự escape (\", \\, \n, \r, \t và mã Unicode hex).
        private String parseString() {
            expect('"');
            StringBuilder out = new StringBuilder();
            while (!isAtEnd()) {
                char ch = input.charAt(pos++);
                if (ch == '"') {
                    return out.toString();
                }
                if (ch < 0x20) {
                    throw new IllegalArgumentException(
                            "Chuỗi JSON chứa ký tự điều khiển chưa escape tại vị trí " + (pos - 1) + ".");
                }
                if (ch == '\\') {
                    if (isAtEnd()) {
                        throw new IllegalArgumentException("Chuỗi escape kết thúc đột ngột.");
                    }
                    char escaped = input.charAt(pos++);
                    switch (escaped) {
                        case '"' -> out.append('"');
                        case '\\' -> out.append('\\');
                        case '/' -> out.append('/');
                        case 'b' -> out.append('\b');
                        case 'f' -> out.append('\f');
                        case 'n' -> out.append('\n');
                        case 'r' -> out.append('\r');
                        case 't' -> out.append('\t');
                        case 'u' -> out.append(parseUnicodeEscape());
                        default -> throw new IllegalArgumentException(
                                "Ký tự escape không hợp lệ '\\" + escaped + "'.");
                    }
                } else {
                    out.append(ch);
                }
            }
            throw new IllegalArgumentException("Chuỗi JSON chưa được đóng bằng dấu '\"'.");
        }

        // Giải mã chuỗi 4 ký tự hex của mã thoát Unicode thành ký tự tương ứng.
        private char parseUnicodeEscape() {
            if (pos + 4 > input.length()) {
                throw new IllegalArgumentException("Mã Unicode escape không đủ 4 ký tự hex.");
            }
            String hex = input.substring(pos, pos + 4);
            pos += 4;
            try {
                return (char) Integer.parseInt(hex, 16);
            } catch (NumberFormatException exception) {
                throw new IllegalArgumentException("Mã Unicode escape không hợp lệ: \\u" + hex, exception);
            }
        }

        // Đọc số JSON (hỗ trợ dấu âm, phần thập phân và ký pháp khoa học e/E) sang BigDecimal.
        private BigDecimal parseNumber() {
            int start = pos;
            if (peek('-')) {
                pos++;
            }
            if (isAtEnd()) {
                throw new IllegalArgumentException("Số JSON không hợp lệ tại vị trí " + start + ".");
            }
            if (peek('0')) {
                pos++;
            } else if (isDigit(input.charAt(pos))) {
                while (!isAtEnd() && isDigit(input.charAt(pos))) {
                    pos++;
                }
            } else {
                throw new IllegalArgumentException("Số JSON không hợp lệ tại vị trí " + start + ".");
            }
            if (peek('.')) {
                pos++;
                if (isAtEnd() || !isDigit(input.charAt(pos))) {
                    throw new IllegalArgumentException("Phần thập phân của số JSON không hợp lệ.");
                }
                while (!isAtEnd() && isDigit(input.charAt(pos))) {
                    pos++;
                }
            }
            if (peek('e') || peek('E')) {
                pos++;
                if (peek('+') || peek('-')) {
                    pos++;
                }
                if (isAtEnd() || !isDigit(input.charAt(pos))) {
                    throw new IllegalArgumentException("Phần mũ của số JSON không hợp lệ.");
                }
                while (!isAtEnd() && isDigit(input.charAt(pos))) {
                    pos++;
                }
            }
            String raw = input.substring(start, pos);
            try {
                return new BigDecimal(raw);
            } catch (NumberFormatException exception) {
                throw new IllegalArgumentException("Không thể phân tích số JSON: " + raw, exception);
            }
        }

        // Đọc các từ khóa hằng số của JSON: true, false, null.
        private Object parseLiteral(String literal, Object value) {
            if (input.startsWith(literal, pos)) {
                pos += literal.length();
                return value;
            }
            throw new IllegalArgumentException(
                    "Từ khóa JSON không hợp lệ tại vị trí " + pos + ".");
        }

        private void expect(char expected) {
            if (isAtEnd() || input.charAt(pos) != expected) {
                throw new IllegalArgumentException(
                        "Mong đợi ký tự '" + expected + "' tại vị trí " + pos + ".");
            }
            pos++;
        }

        private boolean peek(char expected) {
            return !isAtEnd() && input.charAt(pos) == expected;
        }

        private static boolean isDigit(char ch) {
            return ch >= '0' && ch <= '9';
        }
    }
}
