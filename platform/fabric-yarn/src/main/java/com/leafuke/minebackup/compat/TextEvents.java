package com.leafuke.minebackup.compat;

import net.minecraft.text.ClickEvent;
import net.minecraft.text.HoverEvent;
import net.minecraft.text.Text;

import java.net.URI;

/** Constructors are resolved against this Minecraft family's chat API at compile time. */
public final class TextEvents {
    private TextEvents() {}

    public static ClickEvent runCommand(String command) {
        return new ClickEvent(ClickEvent.Action.RUN_COMMAND, command);
    }

    public static ClickEvent suggestCommand(String command) {
        return new ClickEvent(ClickEvent.Action.SUGGEST_COMMAND, command);
    }

    public static ClickEvent openUrl(URI uri) {
        return new ClickEvent(ClickEvent.Action.OPEN_URL, uri.toString());
    }

    public static HoverEvent showText(Text text) {
        return new HoverEvent(HoverEvent.Action.SHOW_TEXT, text);
    }
}
