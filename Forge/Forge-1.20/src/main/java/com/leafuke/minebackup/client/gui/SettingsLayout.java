package com.leafuke.minebackup.client.gui;

import net.minecraft.client.gui.layouts.GridLayout;
import net.minecraft.client.gui.layouts.LayoutElement;

/** A one-row or one-column vanilla layout with spacing in the 1.20 GUI API. */
public final class SettingsLayout extends GridLayout {
    private final boolean vertical;
    private int index;

    private SettingsLayout(boolean vertical, int gap) {
        this.vertical = vertical;
        spacing(gap);
    }

    public static SettingsLayout vertical(int gap) {
        return new SettingsLayout(true, gap);
    }

    public static SettingsLayout horizontal(int gap) {
        return new SettingsLayout(false, gap);
    }

    public <T extends LayoutElement> T addChild(T element) {
        int position = index++;
        return addChild(element, vertical ? position : 0, vertical ? 0 : position);
    }
}
