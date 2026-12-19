package com.leafuke.minebackup.interop;

import com.google.gson.stream.JsonReader;
import java.io.IOException;

final class JsonStrictness {
    private JsonStrictness() {}

    static void configure(JsonReader in, String raw) throws IOException {
        in.setStrictness(com.google.gson.Strictness.STRICT);
    }
}
