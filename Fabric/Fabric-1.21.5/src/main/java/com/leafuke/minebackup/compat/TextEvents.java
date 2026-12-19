package com.leafuke.minebackup.compat;

import net.minecraft.text.ClickEvent;
import net.minecraft.text.HoverEvent;
import net.minecraft.text.Text;

import java.net.URI;

/** Constructors are resolved against this Minecraft family's chat API at compile time. */
public final class TextEvents {
    private TextEvents() {}

    public static ClickEvent runCommand(String command) {
        return new ClickEvent.RunCommand(command);
    }

    public static ClickEvent suggestCommand(String command) {
        return new ClickEvent.SuggestCommand(command);
    }

    public static ClickEvent openUrl(URI uri) {
        return new ClickEvent.OpenUrl(uri);
    }

    public static HoverEvent showText(Text text) {
        return new HoverEvent.ShowText(text);
    }
}
