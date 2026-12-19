package com.leafuke.minebackup.command;

import com.mojang.brigadier.suggestion.Suggestion;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;

/** Presentation carried by Minecraft's existing suggestion tooltip. */
public record RestoreSuggestionDisplay(Component title, String suffix, int order) {
    private static final String KEY = "minebackup.suggestion.current_backup";

    static Component tooltip(CurrentBackupListModel.Row row, int order) {
        return Component.translatableWithFallback(KEY, "%3$s",
                BackupLabels.title(row), row.suffix(), row.fileName(), Integer.toString(order));
    }

    public static RestoreSuggestionDisplay read(Suggestion suggestion) {
        if (!(suggestion.getTooltip() instanceof Component component)
                || !(component.getContents() instanceof TranslatableContents contents)
                || !KEY.equals(contents.getKey())) {
            return null;
        }
        Object[] args = contents.getArgs();
        if (args.length != 4 || !(args[1] instanceof String suffix) || !(args[3] instanceof String order)) {
            return null;
        }
        Component title;
        if (args[0] instanceof Component label) {
            title = label;
        } else if (args[0] instanceof String label) {
            title = Component.literal(label);
        } else {
            return null;
        }
        try {
            int index = Integer.parseInt(order);
            return index < 0 ? null : new RestoreSuggestionDisplay(title, suffix, index);
        } catch (NumberFormatException exception) {
            return null;
        }
    }

    public static List<Suggestion> orderSuggestions(List<Suggestion> suggestions) {
        var ranks = new IdentityHashMap<Suggestion, Integer>(suggestions.size());
        for (Suggestion suggestion : suggestions) {
            var display = read(suggestion);
            if (display == null) {
                return null;
            }
            ranks.put(suggestion, display.order());
        }
        var ordered = new ArrayList<>(suggestions);
        ordered.sort(Comparator.comparingInt(ranks::get));
        return ordered;
    }
}
