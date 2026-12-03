package com.leafuke.minebackup.runtime;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.leafuke.minebackup.api.v2.BackupDetail;
import com.leafuke.minebackup.api.v2.BackupEntry;
import com.leafuke.minebackup.api.v2.BackupId;

import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class BackupCatalogParser {
    private static final String STAMPED_NAME =
            "^\\[[^\\[\\]]+]\\[(\\d{4}-\\d{2}-\\d{2}_\\d{2}-\\d{2}-\\d{2})](.+)\\.";
    private static final Pattern LEGACY_NAME = Pattern.compile(STAMPED_NAME + "(7z|zip)$", Pattern.CASE_INSENSITIVE);
    private static final Pattern ARCHIVE_NAME = Pattern.compile(
            STAMPED_NAME + "(7z|zip|tar|gz|gzip|xz|bz2|bzip2|zst|zstd)$", Pattern.CASE_INSENSITIVE);
    private static final DateTimeFormatter FILE_TIMESTAMP = DateTimeFormatter
            .ofPattern("uuuu-MM-dd_HH-mm-ss")
            .withResolverStyle(ResolverStyle.STRICT);

    private BackupCatalogParser() {
    }

    static List<BackupEntry> parseLegacy(String data) {
        return parseLegacy(data, ZoneId.systemDefault());
    }

    static List<BackupEntry> parseLegacy(String data, ZoneId zoneId) {
        LinkedHashSet<BackupId> entries = new LinkedHashSet<>();
        if (data != null && !data.isBlank()) {
            Arrays.stream(data.split(";"))
                    .map(String::trim)
                    .filter(value -> !value.isEmpty())
                    .map(BackupId::of)
                    .forEach(entries::add);
        }
        return entries.stream().map(entry -> parseEntry(entry, zoneId)).toList();
    }

    static List<BackupDetail> parseInterop(JsonArray rows) {
        var entries = new ArrayList<BackupDetail>(rows.size());
        for (var item : rows) {
            entries.add(detail(item.getAsJsonObject()));
        }
        return List.copyOf(entries);
    }

    static BackupDetail detail(JsonObject row) {
        var ref = BackupId.of(string(row, "backupRef")
                .orElseThrow(() -> new IllegalArgumentException("Missing backup reference")));
        var createdAt = string(row, "createdAt").flatMap(BackupCatalogParser::parseInstant);
        return new BackupDetail(ref, createdAt, string(row, "comment"), string(row, "label"));
    }

    public static Optional<Instant> archiveTimestamp(String label, ZoneId zoneId) {
        Matcher matcher = ARCHIVE_NAME.matcher(label);
        if (!matcher.matches()) {
            return Optional.empty();
        }
        return parseFileTimestamp(matcher.group(1)).flatMap(time -> {
            var offsets = zoneId.getRules().getValidOffsets(time);
            return offsets.size() == 1 ? Optional.of(time.toInstant(offsets.getFirst())) : Optional.empty();
        });
    }

    private static BackupEntry parseEntry(BackupId backupId, ZoneId zoneId) {
        Matcher matcher = LEGACY_NAME.matcher(backupId.value());
        if (!matcher.matches()) {
            return BackupEntry.legacy(backupId);
        }

        String nameBody = matcher.group(2);
        Optional<String> comment = Optional.empty();
        int commentStart = nameBody.lastIndexOf(" [");
        if (commentStart >= 0 && nameBody.endsWith("]")) {
            comment = Optional.of(nameBody.substring(commentStart + 2, nameBody.length() - 1));
        }

        var createdAt = parseFileTimestamp(matcher.group(1)).map(time -> time.atZone(zoneId).toInstant());
        return createdAt.isPresent()
                ? new BackupEntry(backupId, createdAt, OptionalLong.empty(), comment)
                : BackupEntry.legacy(backupId);
    }

    private static Optional<LocalDateTime> parseFileTimestamp(String value) {
        try {
            return Optional.of(LocalDateTime.parse(value, FILE_TIMESTAMP));
        } catch (DateTimeException exception) {
            return Optional.empty();
        }
    }

    private static Optional<Instant> parseInstant(String value) {
        try {
            return Optional.of(Instant.parse(value));
        } catch (DateTimeException exception) {
            return Optional.empty();
        }
    }

    private static Optional<String> string(JsonObject row, String key) {
        var value = row.get(key);
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()
                ? Optional.of(value.getAsString())
                : Optional.empty();
    }
}
