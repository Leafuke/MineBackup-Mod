package com.leafuke.minebackup.interop;

import com.google.gson.stream.JsonReader;
import java.io.IOException;

final class JsonStrictness {
    private JsonStrictness() {}

    static void configure(JsonReader in, String raw) throws IOException {
        validateLegacyJsonTokens(raw);
        in.setLenient(false);
    }

    // Gson 2.10's non-lenient reader still accepts mixed-case literals, raw control
    // characters and a few non-JSON escapes. Check these before interpreting the document.
    private static void validateLegacyJsonTokens(String raw) throws IOException {
        boolean inString = false;
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c == '"') {
                inString = !inString;
            } else if (inString) {
                if (c < 0x20) throw new IOException("invalid_message");
                if (c == '\\') {
                    if (++i >= raw.length() || "\"\\/bfnrtu".indexOf(raw.charAt(i)) < 0)
                        throw new IOException("invalid_message");
                }
            } else {
                String literal = switch (c) {
                    case 't', 'T' -> "true";
                    case 'f', 'F' -> "false";
                    case 'n', 'N' -> "null";
                    default -> null;
                };
                if (literal != null) {
                    if (!raw.startsWith(literal, i)) throw new IOException("invalid_message");
                    i += literal.length() - 1;
                }
            }
        }
    }
}
