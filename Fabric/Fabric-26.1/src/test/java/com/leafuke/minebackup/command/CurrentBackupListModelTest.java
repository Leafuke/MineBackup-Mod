package com.leafuke.minebackup.command;

import com.leafuke.minebackup.api.v2.BackupCatalogDetailsResult;
import com.leafuke.minebackup.api.v2.BackupCatalogResult;
import com.leafuke.minebackup.api.v2.BackupDetail;
import com.leafuke.minebackup.api.v2.BackupId;
import com.mojang.brigadier.suggestion.Suggestion;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import io.netty.buffer.Unpooled;
import net.minecraft.SharedConstants;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.protocol.game.ClientboundCommandSuggestionsPacket;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CurrentBackupListModelTest {
    @Test
    void sortsNewestFirstAndPaginatesFiveEntries() {
        List<BackupDetail> entries = new ArrayList<>();
        entries.add(legacy("legacy.zip"));
        for (int hour = 0; hour < 7; hour++) {
            entries.add(entry(
                    "backup-" + hour + ".7z",
                    "2026-07-30T0" + hour + ":00:00Z",
                    hour == 6 ? "latest" : null));
        }

        var first = CurrentBackupListModel.create(entries, 1, ZoneId.of("UTC"));
        assertEquals(1, first.currentPage());
        assertEquals(2, first.totalPages());
        assertEquals(8, first.totalEntries());
        assertEquals(5, first.rows().size());
        assertEquals("backup-6.7z", first.rows().getFirst().reference());
        assertEquals("2026-07-30 06:00:00", first.rows().getFirst().text().timestamp().orElseThrow());
        assertEquals("latest", first.rows().getFirst().text().comment());
        assertFalse(first.hasPrevious());
        assertTrue(first.hasNext());

        var last = CurrentBackupListModel.create(entries, 99, ZoneId.of("UTC"));
        assertEquals(2, last.currentPage());
        assertEquals(3, last.rows().size());
        assertEquals("legacy.zip", last.rows().getLast().reference());
        assertTrue(last.rows().getLast().text().timestamp().isEmpty());
        assertTrue(last.hasPrevious());
        assertFalse(last.hasNext());
    }

    @Test
    void ordersUnknownTimesDeterministicallyAndEscapesRestoreCommand() {
        var page = CurrentBackupListModel.create(
                List.of(legacy("quoted \"old\".7z"), legacy("first old.zip")),
                1,
                ZoneId.of("UTC"));

        assertEquals("first old.zip", page.rows().getFirst().reference());
        assertEquals("/mb restore \"first old.zip\"", page.rows().getFirst().restoreCommand());
        assertEquals(
                "/mb restore \"quoted \\\"old\\\".7z\"",
                page.rows().get(1).restoreCommand());
    }

    @Test
    void emptyCatalogUsesSingleEmptyPage() {
        var page = CurrentBackupListModel.create(List.of(), 5, ZoneId.of("UTC"));

        assertEquals(1, page.currentPage());
        assertEquals(1, page.totalPages());
        assertEquals(0, page.totalEntries());
        assertTrue(page.rows().isEmpty());
        assertFalse(page.hasPrevious());
        assertFalse(page.hasNext());
    }

    @Test
    void numbersIdenticalCaptionsBeforeFilteringAndPaging() {
        var zone = ZoneId.of("UTC");
        var entries = new ArrayList<BackupDetail>();
        for (int i = 0; i < 4; i++) {
            entries.add(entry("later-" + i, "2026-12-01T12:00:00Z", null));
        }
        entries.add(entry("beta", "2026-12-01T11:00:00Z", "checkpoint"));
        entries.add(entry("alpha", "2026-12-01T11:00:00Z", "checkpoint"));

        var first = CurrentBackupListModel.create(entries, 1, zone).rows().getLast();
        var second = CurrentBackupListModel.create(entries, 2, zone).rows().getFirst();
        assertEquals("alpha", first.reference());
        assertEquals(" #1", first.suffix());
        assertEquals("beta", second.reference());
        assertEquals(" #2", second.suffix());
        assertEquals("/mb restore beta", second.restoreCommand());

        String input = "/mb restore beta";
        var result = new BackupCatalogDetailsResult(BackupCatalogResult.Outcome.SUCCESS, entries, Optional.empty());
        var matching = CommandSuggestions.currentBackupSuggestions(new SuggestionsBuilder(input, 12), result, zone);
        // Brigadier omits a suggestion identical to the already typed argument.
        assertTrue(matching.isEmpty());
        var prefix = CommandSuggestions.currentBackupSuggestions(new SuggestionsBuilder("/mb restore bet", 12), result, zone);
        assertEquals(" #2", RestoreSuggestionDisplay.read(prefix.getList().getFirst()).suffix());
    }

    @Test
    void usesLegacyFilenameOnlyForMissingTimeAndSearchesIt() {
        var entry = new BackupDetail(BackupId.of("opaque"), Optional.empty(), Optional.empty(),
                Optional.of("[Full][2026-12-01_13-34-14]World [old text].7z"));
        var zone = ZoneId.of("Asia/Shanghai");
        var row = CurrentBackupListModel.rows(List.of(entry), zone).getFirst();
        assertEquals("2026-12-01 13:34:14", row.text().timestamp().orElseThrow());
        assertEquals("", row.text().comment());
        assertEquals("2026-12-01 13:34:14", BackupLabels.title(row).getString());

        var result = new BackupCatalogDetailsResult(BackupCatalogResult.Outcome.SUCCESS, List.of(entry), Optional.empty());
        for (String filter : List.of("13:34", "old text")) {
            var suggestions = CommandSuggestions.currentBackupSuggestions(
                    new SuggestionsBuilder("/mb restore " + filter, 12), result, zone);
            assertEquals("opaque", suggestions.getList().getFirst().getText());
        }
    }

    @Test
    void sortAndCaptionSurviveVanillaTooltipSerializationWithoutChangingTheInsertion() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var zone = ZoneId.of("UTC");
        String input = "/mb restore check";
        var entries = List.of(
                entry("a-old", "2026-12-01T11:00:00Z", "checkpoint one"),
                entry("z-new", "2026-12-01T12:00:00Z", "checkpoint two"));
        var result = new BackupCatalogDetailsResult(BackupCatalogResult.Outcome.SUCCESS, entries, Optional.empty());
        var suggestions = CommandSuggestions.currentBackupSuggestions(new SuggestionsBuilder(input, 12), result, zone);
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        List<Suggestion> ordered;
        try {
            var codec = ClientboundCommandSuggestionsPacket.STREAM_CODEC;
            codec.encode(buffer, new ClientboundCommandSuggestionsPacket(1, suggestions));
            var fromPacket = codec.decode(buffer).toSuggestions();
            ordered = RestoreSuggestionDisplay.orderSuggestions(fromPacket.getList());
        } finally {
            buffer.release();
        }
        assertEquals(List.of("z-new", "a-old"), ordered.stream().map(Suggestion::getText).toList());
        var latest = ordered.getFirst();
        assertEquals("2026-12-01 12:00:00 checkpoint two", RestoreSuggestionDisplay.read(latest).title().getString());
        assertEquals("/mb restore z-new", latest.apply(input));
    }

    private static BackupDetail entry(String fileName, String createdAt, String comment) {
        return new BackupDetail(
                BackupId.of(fileName),
                Optional.of(Instant.parse(createdAt)),
                Optional.ofNullable(comment),
                Optional.of(fileName));
    }

    private static BackupDetail legacy(String fileName) {
        return new BackupDetail(BackupId.of(fileName), Optional.empty(), Optional.empty(), Optional.of(fileName));
    }
}
