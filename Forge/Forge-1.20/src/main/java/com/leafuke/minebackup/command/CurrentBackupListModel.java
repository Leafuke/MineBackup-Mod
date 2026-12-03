package com.leafuke.minebackup.command;

import com.leafuke.minebackup.api.v2.BackupDetail;
import com.leafuke.minebackup.runtime.BackupCatalogParser;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

import java.time.DateTimeException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

final class CurrentBackupListModel {
    static final int PAGE_SIZE = 5;
    private static final int CAPTION_LIMIT = 512;
    private static final int CHAT_COMMENT_LIMIT = 32;
    private static final int TOOLTIP_LIMIT = 2048;
    private static final DateTimeFormatter DISPLAY_TIMESTAMP =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.ROOT);
    private static final Pattern LINE_CONTROLS = Pattern.compile("[\\p{Cc}\\p{Zl}\\p{Zp}§]+");

    private CurrentBackupListModel() {
    }

    static Page create(List<BackupDetail> source, int requestedPage, ZoneId zoneId) {
        List<Row> allRows = rows(source, zoneId);
        int totalPages = Math.max(1, (allRows.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        int currentPage = Math.max(1, Math.min(totalPages, requestedPage));
        int fromIndex = Math.min((currentPage - 1) * PAGE_SIZE, allRows.size());
        int toIndex = Math.min(fromIndex + PAGE_SIZE, allRows.size());

        return new Page(
                currentPage,
                totalPages,
                allRows.size(),
                allRows.subList(fromIndex, toIndex),
                currentPage > 1,
                currentPage < totalPages);
    }

    static List<Row> rows(List<BackupDetail> source, ZoneId zoneId) {
        var formatter = DISPLAY_TIMESTAMP.withZone(zoneId);
        var sorted = source.stream()
                .map(entry -> {
                    var date = entry.createdAt().or(() ->
                            entry.label().flatMap(label -> BackupCatalogParser.archiveTimestamp(label, zoneId)));
                    var timestamp = date.flatMap(time -> format(time, formatter));
                    return new DatedBackup(entry, timestamp.isPresent() ? date : Optional.empty(), timestamp);
                })
                .sorted(Comparator.comparing(
                                (DatedBackup entry) -> entry.date().orElse(Instant.MIN), Comparator.reverseOrder())
                        .thenComparing(entry -> entry.backup().backupId().value()))
                .toList();

        var rows = new ArrayList<Row>(sorted.size());
        var counts = new HashMap<RowText, Integer>();
        for (DatedBackup entry : sorted) {
            var caption = new RowText(entry.timestamp(), entry.backup().comment()
                    .map(CurrentBackupListModel::singleLine).map(value -> preview(value, CAPTION_LIMIT)).orElse(""));
            counts.merge(caption, 1, Integer::sum);
            rows.add(new Row(entry.backup(), caption, 0));
        }

        var numbers = new HashMap<RowText, Integer>();
        return rows.stream().map(row -> counts.get(row.text()) == 1
                ? row
                : new Row(row.backup(), row.text(), numbers.merge(row.text(), 1, Integer::sum))).toList();
    }

    private static Optional<String> format(Instant instant, DateTimeFormatter formatter) {
        try {
            return Optional.of(formatter.format(instant));
        } catch (DateTimeException exception) {
            return Optional.empty();
        }
    }

    private static String singleLine(String value) {
        return LINE_CONTROLS.matcher(value).replaceAll(" ").strip();
    }

    static String fileName(String label) {
        int separator = Math.max(label.lastIndexOf('/'), label.lastIndexOf('\\'));
        return preview(singleLine(label.substring(separator + 1)), TOOLTIP_LIMIT);
    }

    private static String preview(String value, int limit) {
        if (value.length() <= limit || value.codePointCount(0, value.length()) <= limit) {
            return value;
        }
        return value.substring(0, value.offsetByCodePoints(0, limit - 1)) + "…";
    }

    private record DatedBackup(BackupDetail backup, Optional<Instant> date, Optional<String> timestamp) {
    }

    record RowText(Optional<String> timestamp, String comment) {
    }

    record Page(
            int currentPage,
            int totalPages,
            int totalEntries,
            List<Row> rows,
            boolean hasPrevious,
            boolean hasNext) {
        Page {
            rows = List.copyOf(rows);
        }
    }

    record Row(BackupDetail backup, RowText text, int duplicateNumber) {
        String reference() {
            return backup.backupId().value();
        }

        String argument() {
            return StringArgumentType.escapeIfRequired(reference());
        }

        String restoreCommand() {
            return "/mb restore " + argument();
        }

        String suffix() {
            return duplicateNumber > 0 ? " #" + duplicateNumber : "";
        }

        MutableComponent timeLabel() {
            return text.timestamp().map(Component::literal).orElseGet(() ->
                    Component.translatableWithFallback("minebackup.message.list_current_backups.unknown_time", "Unknown time"));
        }

        String chatComment() {
            return preview(text.comment(), CHAT_COMMENT_LIMIT);
        }

        Component title() {
            var title = timeLabel();
            if (!text.comment().isEmpty()) {
                title.append(" ").append(Component.literal(text.comment()));
            }
            return title;
        }

        String fileName() {
            return backup.label().filter(label -> !label.isBlank())
                    .map(CurrentBackupListModel::fileName)
                    .orElseGet(() -> {
                        String legacyName = CurrentBackupListModel.fileName(reference());
                        return legacyName.lastIndexOf('.') > 0 ? legacyName : "";
                    });
        }

        int estimatedSuggestionBytes(String argument) {
            int characters = argument.length() + text.comment().length() + fileName().length();
            // NBT's modified UTF-8 uses up to three bytes per UTF-16 code unit.
            return 512 + 3 * characters;
        }
    }
}
