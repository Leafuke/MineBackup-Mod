package com.leafuke.minebackup.compat;

import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.Component;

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

    public static HoverEvent showText(Component text) {
        return new HoverEvent.ShowText(text);
    }
}
