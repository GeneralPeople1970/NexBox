package com.nexbox.core.core.system.am;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Set;
import java.util.UUID;

import android.util.Base64;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

final class PendingIntentStoreRecovery {
    private static final int MAX_JSON_DEPTH = 64;
    private static final int MAX_PAYLOAD_BYTES = 512 * 1024;
    private static final int MAX_ENCODED_PAYLOAD_LENGTH = ((MAX_PAYLOAD_BYTES + 2) / 3) * 4;

    private PendingIntentStoreRecovery() { }

    static JSONObject parseSingleObject(String contents) throws JSONException {
        if (contents == null) throw new JSONException("Missing PendingIntent registry");
        new StrictJsonScanner(contents).validateObject();
        JSONTokener parser = new JSONTokener(contents);
        Object root = parser.nextValue();
        if (!(root instanceof JSONObject)) {
            throw parser.syntaxError("Expected a JSON object");
        }
        JSONObject object = (JSONObject) root;
        validateRegistry(object);
        return object;
    }

    static String decodeUtf8(byte[] contents) throws CharacterCodingException {
        return StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(contents)).toString();
    }

    private static void validateRegistry(JSONObject registry) throws JSONException {
        Iterator<String> keys = registry.keys();
        while (keys.hasNext()) {
            String id = keys.next();
            if (!isCanonicalUuid(id)) throw new JSONException("Invalid PendingIntent registry id");
            Object value = registry.opt(id);
            if (!(value instanceof JSONObject)) throw new JSONException("Invalid PendingIntent registry record");
            JSONObject entry = (JSONObject) value;
            int user = requireInt(entry, "user");
            long generation = requireLong(entry, "generation");
            String packageName = requireString(entry, "package");
            int type = requireInt(entry, "type");
            requireInt(entry, "flags");
            String key = requireString(entry, "key");
            if (user < 0 || generation <= 0 || packageName.isEmpty() || key.isEmpty()
                    || type != 1 && type != 2 && type != 4) {
                throw new JSONException("Invalid PendingIntent registry record values");
            }

            boolean hasPayload = entry.has("payload");
            boolean hasRuntimePayload = entry.has("runtimePayload");
            if (hasPayload == hasRuntimePayload) {
                throw new JSONException("PendingIntent record must have exactly one payload");
            }
            if (hasPayload) {
                String payload = requireString(entry, "payload");
                if (payload.isEmpty() || payload.length() > MAX_ENCODED_PAYLOAD_LENGTH) {
                    throw new JSONException("Invalid encoded PendingIntent payload length");
                }
                try {
                    byte[] decoded = Base64.decode(payload, Base64.NO_WRAP);
                    if (decoded.length > MAX_PAYLOAD_BYTES) throw new JSONException("PendingIntent payload exceeds its limit");
                    if (!payload.equals(Base64.encodeToString(decoded, Base64.NO_WRAP))) {
                        throw new JSONException("Noncanonical encoded PendingIntent payload");
                    }
                } catch (IllegalArgumentException invalidBase64) {
                    throw new JSONException("Invalid encoded PendingIntent payload", invalidBase64);
                }
            } else if (!isCanonicalUuid(requireString(entry, "runtimePayload"))) {
                throw new JSONException("Invalid PendingIntent runtime payload id");
            }
        }
    }

    static boolean isDefinitelyAbsent(File... paths) throws IOException {
        for (File path : paths) {
            if (!Files.notExists(path.toPath(), LinkOption.NOFOLLOW_LINKS)) return false;
        }
        return true;
    }

    private static int requireInt(JSONObject entry, String name) throws JSONException {
        Object value = entry.opt(name);
        if (!(value instanceof Integer)) throw new JSONException("Invalid PendingIntent record field: " + name);
        return (Integer) value;
    }

    private static long requireLong(JSONObject entry, String name) throws JSONException {
        Object value = entry.opt(name);
        if (!(value instanceof Integer) && !(value instanceof Long)) {
            throw new JSONException("Invalid PendingIntent record field: " + name);
        }
        return ((Number) value).longValue();
    }

    private static String requireString(JSONObject entry, String name) throws JSONException {
        Object value = entry.opt(name);
        if (!(value instanceof String)) throw new JSONException("Invalid PendingIntent record field: " + name);
        return (String) value;
    }

    private static boolean isCanonicalUuid(String value) {
        if (value == null || value.isEmpty()) return false;
        try {
            return UUID.fromString(value).toString().equals(value);
        } catch (IllegalArgumentException invalidUuid) {
            return false;
        }
    }

    private static final class StrictJsonScanner {
        private final String source;
        private int position;

        StrictJsonScanner(String source) {
            this.source = source;
        }

        void validateObject() throws JSONException {
            skipWhitespace();
            if (peek() != '{') throw error("Expected a JSON object");
            parseObject(1);
            skipWhitespace();
            if (position != source.length()) throw error("Unexpected trailing data");
        }

        private void parseValue(int depth) throws JSONException {
            if (depth > MAX_JSON_DEPTH) throw error("JSON nesting is too deep");
            skipWhitespace();
            char value = peek();
            if (value == '{') {
                parseObject(depth);
            } else if (value == '[') {
                parseArray(depth);
            } else if (value == '"') {
                parseString();
            } else if (value == 't') {
                parseLiteral("true");
            } else if (value == 'f') {
                parseLiteral("false");
            } else if (value == 'n') {
                parseLiteral("null");
            } else {
                parseNumber();
            }
        }

        private void parseObject(int depth) throws JSONException {
            expect('{');
            skipWhitespace();
            if (consume('}')) return;
            Set<String> names = new HashSet<>();
            while (true) {
                skipWhitespace();
                if (peek() != '"') throw error("Expected a quoted object name");
                String name = parseString();
                if (!names.add(name)) throw error("Duplicate object name");
                skipWhitespace();
                expect(':');
                parseValue(depth + 1);
                skipWhitespace();
                if (consume('}')) return;
                expect(',');
            }
        }

        private void parseArray(int depth) throws JSONException {
            expect('[');
            skipWhitespace();
            if (consume(']')) return;
            while (true) {
                parseValue(depth + 1);
                skipWhitespace();
                if (consume(']')) return;
                expect(',');
            }
        }

        private String parseString() throws JSONException {
            expect('"');
            StringBuilder value = new StringBuilder();
            while (position < source.length()) {
                char current = source.charAt(position++);
                if (current == '"') return value.toString();
                if (current < 0x20) throw error("Unescaped control character");
                if (current != '\\') {
                    value.append(current);
                    continue;
                }
                if (position >= source.length()) throw error("Unterminated escape sequence");
                char escaped = source.charAt(position++);
                switch (escaped) {
                    case '"': case '\\': case '/': value.append(escaped); break;
                    case 'b': value.append('\b'); break;
                    case 'f': value.append('\f'); break;
                    case 'n': value.append('\n'); break;
                    case 'r': value.append('\r'); break;
                    case 't': value.append('\t'); break;
                    case 'u':
                        if (source.length() - position < 4) throw error("Incomplete Unicode escape");
                        int code = 0;
                        for (int index = 0; index < 4; index++) {
                            int digit = Character.digit(source.charAt(position++), 16);
                            if (digit < 0) throw error("Invalid Unicode escape");
                            code = code * 16 + digit;
                        }
                        value.append((char) code);
                        break;
                    default: throw error("Invalid string escape");
                }
            }
            throw error("Unterminated string");
        }

        private void parseNumber() throws JSONException {
            consume('-');
            if (consume('0')) {
                if (isDigit(peek())) throw error("Leading zero in number");
            } else {
                if (!isOneToNine(peek())) throw error("Invalid JSON value");
                position++;
                while (isDigit(peek())) position++;
            }
            if (consume('.')) {
                if (!isDigit(peek())) throw error("Invalid fraction");
                while (isDigit(peek())) position++;
            }
            if (consume('e') || consume('E')) {
                if (!consume('+')) consume('-');
                if (!isDigit(peek())) throw error("Invalid exponent");
                while (isDigit(peek())) position++;
            }
        }

        private void parseLiteral(String literal) throws JSONException {
            if (!source.startsWith(literal, position)) throw error("Invalid JSON literal");
            position += literal.length();
        }

        private void skipWhitespace() {
            while (position < source.length()) {
                char value = source.charAt(position);
                if (value != ' ' && value != '\t' && value != '\r' && value != '\n') return;
                position++;
            }
        }

        private void expect(char expected) throws JSONException {
            if (!consume(expected)) throw error("Expected '" + expected + "'");
        }

        private boolean consume(char expected) {
            if (peek() != expected) return false;
            position++;
            return true;
        }

        private char peek() {
            return position < source.length() ? source.charAt(position) : '\0';
        }

        private static boolean isDigit(char value) {
            return value >= '0' && value <= '9';
        }

        private static boolean isOneToNine(char value) {
            return value >= '1' && value <= '9';
        }

        private JSONException error(String message) {
            return new JSONException(message + " at character " + position);
        }
    }
}
