package com.leafuke.minebackup.client;

import com.leafuke.minebackup.command.RestoreSuggestionDisplay;
import com.mojang.brigadier.suggestion.Suggestion;
import net.minecraft.client.gui.Font;

public final class RestoreSuggestionText {
    private RestoreSuggestionText() {
    }

    public static String forDisplay(Suggestion suggestion, Font font, int width) {
        var display = RestoreSuggestionDisplay.read(suggestion);
        if (display == null) {
            return suggestion.getText();
        }
        String title = display.title().getString();
        String suffix = display.suffix();
        int available = width - font.width(suffix);
        if (font.width(title) > available) {
            title = font.plainSubstrByWidth(title, Math.max(0, available - font.width("…"))) + "…";
        }
        return title + suffix;
    }
}
