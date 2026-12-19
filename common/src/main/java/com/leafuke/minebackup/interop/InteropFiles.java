package com.leafuke.minebackup.interop;

import com.google.gson.JsonObject;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Small process-independent records. Nothing is written to a world directory. */
public final class InteropFiles {
    private InteropFiles() {}

    public enum Location {
        LEGACY, PROFILE;

        public void write(JsonObject record) {
            if (this == PROFILE) record.addProperty("storage", "profile");
        }

        public static Location read(JsonObject record) throws IOException {
            if (!record.has("storage")) return LEGACY;
            return switch (InteropWire.string(record, "storage")) {
                case "legacy" -> LEGACY;
                case "profile" -> PROFILE;
                default -> throw new IOException("invalid_interop_storage");
            };
        }

        public Path root() throws IOException {
            if (!windows()) return unixRoot();
            String variable = this == PROFILE ? "USERPROFILE" : "LOCALAPPDATA";
            String folder = System.getenv(variable);
            if (folder == null || folder.isBlank()) throw new IOException(variable + " is unavailable");
            Path base = Path.of(folder);
            if (!base.isAbsolute()) throw new IOException(variable + " must be an absolute path");
            return base.resolve("FolderRewind/interop-v3");
        }
    }

    public static boolean windows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows");
    }

    public record Endpoint(String product, UUID domain, UUID instance, String label, Location location) {
        public Endpoint(String product, UUID domain, UUID instance, String label) {
            this(product, domain, instance, label, Location.LEGACY);
        }

        public boolean sameProcess(Endpoint other) {
            return other != null && product.equals(other.product) && domain.equals(other.domain)
                    && instance.equals(other.instance);
        }

        public String choice() {
            return product + "/" + domain;
        }

        public String display() {
            return label + " (" + domain.toString().substring(0, 8) + ")";
        }

        static Endpoint read(Path f, Location location) throws IOException {
            JsonObject j = readObject(f);
            InteropWire.integer(j, "format", 1, 1);
            InteropWire.integer(j, "protocolMajor", 3, 3);
            String product = InteropWire.string(j, "product");
            if (!Set.of("folderrewind", "minebackup").contains(product))
                throw new IOException("unknown_product");
            UUID instance = InteropWire.uuid(j, "instanceId");
            if (!f.getFileName().toString().equals(instance + ".json"))
                throw new IOException("wrong_instance");
            return new Endpoint(
                    product,
                    InteropWire.uuid(j, "domainId"),
                    instance,
                    InteropWire.string(j, "label"), location);
        }
    }

    private static Path unixRoot() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        Path home = Path.of(System.getProperty("user.home"));
        if (!os.contains("mac")) home = unixHome(home);
        return os.contains("mac")
                ? home.resolve("Library/Application Support/FolderRewind/interop-v3")
                : home.resolve(".local/state/folderrewind/interop-v3");
    }

    private static Path unixHome(Path fallback) {
        // The native passwd entry is stable across GUI launchers and systemd environments.
        try {
            long uid = ((Number) Files.getAttribute(Path.of("/proc/self"), "unix:uid")).longValue();
            try (var lines = Files.lines(Path.of("/etc/passwd"))) {
                var entry =
                        lines.map(s -> s.split(":", -1))
                                .filter(p -> p.length == 7 && p[2].equals(Long.toString(uid)))
                                .map(p -> Path.of(p[5]))
                                .filter(Path::isAbsolute)
                                .findFirst();
                if (entry.isPresent()) return entry.get();
            }
            // The VM initializes user.home from the native account database, including NSS.
        } catch (IOException | UnsupportedOperationException ignored) {
        }
        return fallback;
    }

    record Inventory(List<Endpoint> endpoints, boolean incomplete) {}

    static Inventory scan(Path directory, Location location) throws IOException {
        var records = new ArrayList<Endpoint>();
        boolean incomplete = false;
        int total = 0;
        try (var files = Files.newDirectoryStream(directory, "*.json")) {
            for (Path path : files) {
                if (++total > 64) {
                    incomplete = true;
                    break;
                }
                try {
                    records.add(Endpoint.read(path, location));
                } catch (IOException | RuntimeException invalid) {
                    incomplete = true;
                }
            }
        } catch (NoSuchFileException missing) {
            if (Files.notExists(directory)) return new Inventory(List.of(), false);
            throw missing;
        }
        return new Inventory(List.copyOf(records), incomplete);
    }

    public static List<Endpoint> endpoints(Location location) throws IOException {
        return endpoints(location.root().resolve("endpoints"), location);
    }

    static List<Endpoint> endpoints(Path directory, Location location) throws IOException {
        return scan(directory, location).endpoints();
    }

    public static JsonObject readObject(Path file) throws IOException {
        try (var in = Files.newInputStream(file)) {
            byte[] data = in.readNBytes(65537);
            if (data.length > 65536) throw new IOException("oversized_record");
            String text =
                    StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(data)).toString();
            return InteropWire.decode(text, 65536);
        }
    }

    public static void writeObject(Path file, JsonObject object) throws IOException {
        Files.createDirectories(file.getParent());
        Path temporary = Files.createTempFile(file.getParent(), ".interop-", ".tmp");
        try {
            byte[] data = InteropWire.encode(object).getBytes(StandardCharsets.UTF_8);
            try (var channel = FileChannel.open(temporary, StandardOpenOption.WRITE)) {
                var buffer = ByteBuffer.wrap(data);
                while (buffer.hasRemaining()) channel.write(buffer);
                channel.force(true);
            }
            Files.move(
                    temporary,
                    file,
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
            if (!System.getProperty("os.name", "").startsWith("Windows")) {
                try (var dir = FileChannel.open(file.getParent(), StandardOpenOption.READ)) {
                    dir.force(true);
                }
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }
}
