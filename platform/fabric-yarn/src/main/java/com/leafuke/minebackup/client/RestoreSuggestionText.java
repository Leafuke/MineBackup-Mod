package com.leafuke.minebackup.client;

import com.leafuke.minebackup.command.RestoreSuggestionDisplay;
import com.mojang.brigadier.suggestion.Suggestion;
import net.minecraft.client.font.TextRenderer;

public final class RestoreSuggestionText {
    private RestoreSuggestionText() {
    }

    public static String forDisplay(Suggestion suggestion, TextRenderer font, int width) {
        var display = RestoreSuggestionDisplay.read(suggestion);
        if (display == null) {
            return suggestion.getText();
        }
        String title = display.title().getString();
        String suffix = display.suffix();
        int available = width - font.getWidth(suffix);
        if (font.getWidth(title) > available) {
            title = font.trimToWidth(title, Math.max(0, available - font.getWidth("…"))) + "…";
        }
        return title + suffix;
    }
}
