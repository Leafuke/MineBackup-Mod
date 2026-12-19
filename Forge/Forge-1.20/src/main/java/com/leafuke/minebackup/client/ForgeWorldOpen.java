package com.leafuke.minebackup.client;

import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.worldselection.WorldOpenFlows;
import net.minecraft.network.chat.Component;

final class ForgeWorldOpen {
    private ForgeWorldOpen() {}

    static void open(WorldOpenFlows flows, Screen parent, String levelId, Runnable cancelled) {
        // Forge 46 and 47 signal cancellation by returning to this screen.
        flows.loadLevel(new Screen(parent == null ? Component.empty() : parent.getTitle()) {
            @Override public void tick() {
                minecraft.setScreen(parent);
                cancelled.run();
            }
        }, levelId);
    }
}
