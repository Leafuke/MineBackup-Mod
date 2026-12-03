package com.leafuke.minebackup.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.worldselection.WorldOpenFlows;
import net.minecraft.network.chat.Component;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

final class ForgeWorldOpen {
    private static final Method NEW_ENTRY = findNewEntry();

    private ForgeWorldOpen() {}

    static void open(WorldOpenFlows flows, Screen parent, String levelId, Runnable cancelled) {
        if (NEW_ENTRY == null) {
            openLegacy(flows, parent, levelId, cancelled);
        } else {
            openModern(flows, levelId, () -> {
                Minecraft.getInstance().setScreen(parent);
                cancelled.run();
            });
        }
    }

    static void openLegacy(WorldOpenFlows flows, Screen parent, String levelId, Runnable cancelled) {
        // 1.20–1.20.2 signal cancellation by returning to the supplied page.
        flows.loadLevel(new Screen(parent == null ? Component.empty() : parent.getTitle()) {
            @Override public void tick() {
                minecraft.setScreen(parent);
                cancelled.run();
            }
        }, levelId);
    }

    static void openModern(WorldOpenFlows flows, String levelId, Runnable cancelled) {
        try {
            NEW_ENTRY.invoke(flows, levelId, cancelled);
        } catch (IllegalAccessException exception) {
            throw new IllegalStateException("Cannot access the Forge world-opening entry", exception);
        } catch (InvocationTargetException exception) {
            throw new IllegalStateException("Forge world opening failed", exception.getCause());
        }
    }

    private static Method findNewEntry() {
        // The release JAR runs with SRG names. Official names are used in development.
        for (String name : new String[]{"m_306404_", "checkForBackupAndLoad"}) {
            try {
                return WorldOpenFlows.class.getMethod(name, String.class, Runnable.class);
            } catch (NoSuchMethodException ignored) {
                // Try the other mapping namespace.
            }
        }
        return null;
    }
}
