package com.leafuke.minebackup.dedicated;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.stream.JsonReader;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.jar.JarFile;
import java.util.zip.ZipFile;

/** A child JVM cannot see a mod loader's virtual file systems. */
final class SidecarClasspath {
    private static final String ENTRY = "com/leafuke/minebackup/dedicated/DedicatedRestoreSidecar.class";
    private SidecarClasspath() {}

    static String resolve(List<Path> origins) {
        var usable = origins.stream().filter(SidecarClasspath::containsSidecar)
                .map(path -> path.toAbsolutePath().normalize().toString()).distinct().toList();
        if (usable.isEmpty()) throw new IllegalStateException("No physical MineBackup sidecar JAR or class directory");
        return String.join(File.pathSeparator, usable);
    }

    static String codecClasspath() throws IOException {
        var source = Gson.class.getProtectionDomain().getCodeSource();
        if (source == null || source.getLocation() == null) throw new IOException("missing_sidecar_codec");
        try {
            Path origin = Path.of(source.getLocation().toURI());
            var fileSystem = origin.getFileSystem();
            if ("union".equals(fileSystem.provider().getScheme())) {
                // Older Forge and NeoForge return a SecureJar union root for the module.
                // The newer loader and ordinary development classpaths return physical paths.
                origin = (Path) fileSystem.getClass().getMethod("getPrimaryPath").invoke(fileSystem);
            }
            if (!"file".equals(origin.getFileSystem().provider().getScheme())) {
                throw new IOException("missing_sidecar_codec");
            }
            origin = origin.toRealPath();
            if (origin.toString().indexOf(File.pathSeparatorChar) >= 0 || !matchesCodec(origin)) {
                throw new IOException("missing_sidecar_codec");
            }
            return origin.toString();
        } catch (URISyntaxException | ReflectiveOperationException | RuntimeException exception) {
            throw new IOException("missing_sidecar_codec", exception);
        }
    }

    private static boolean matchesCodec(Path origin) throws IOException {
        // Verify the classes used by the Sidecar against the loader's resources. A union
        // can contain overlay paths whose classes differ from those in its primary path.
        try (var archive = Files.isDirectory(origin) ? null
                : new JarFile(origin.toFile(), false, JarFile.OPEN_READ, Runtime.version())) {
            for (Class<?> type : List.of(Gson.class, JsonObject.class, JsonReader.class)) {
                String name = type.getName().replace('.', '/') + ".class";
                try (var loaded = type.getResourceAsStream("/" + name);
                        var physical = openClass(origin, archive, name)) {
                    if (loaded == null || physical == null
                            || !Arrays.equals(loaded.readAllBytes(), physical.readAllBytes())) return false;
                }
            }
        }
        return true;
    }

    private static InputStream openClass(Path origin, JarFile archive, String name) throws IOException {
        if (archive != null) {
            var entry = archive.getJarEntry(name);
            return entry == null ? null : archive.getInputStream(entry);
        }
        Path file = origin.resolve(name);
        return Files.isRegularFile(file) ? Files.newInputStream(file) : null;
    }

    private static boolean containsSidecar(Path path) {
        if (path == null || !"file".equalsIgnoreCase(path.getFileSystem().provider().getScheme())) return false;
        if (Files.isDirectory(path)) return Files.isRegularFile(path.resolve(ENTRY));
        if (!Files.isRegularFile(path)) return false;
        try (var archive = new ZipFile(path.toFile())) {
            return archive.getEntry(ENTRY) != null;
        } catch (IOException exception) {
            return false;
        }
    }
}
