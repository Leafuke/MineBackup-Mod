package com.leafuke.minebackup.client.gui;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.commands.Commands;
import net.minecraftforge.client.ConfigScreenHandler;
import net.minecraftforge.client.event.RegisterClientCommandsEvent;
import net.minecraftforge.client.event.RegisterKeyMappingsEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.ModLoadingContext;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;

public final class ConfigEntry {
    private static final KeyMapping OPEN = new KeyMapping(
            "minebackup.config.key", InputConstants.UNKNOWN.getValue(), KeyMapping.CATEGORY_MISC);
    private static ClientPacketListener pendingConnection;

    private ConfigEntry() {}

    public static void register() {
        ModLoadingContext.get().registerExtensionPoint(ConfigScreenHandler.ConfigScreenFactory.class,
                () -> new ConfigScreenHandler.ConfigScreenFactory(
                        (client, parent) -> new MineBackupConfigScreen(parent)));
        FMLJavaModLoadingContext.get().getModEventBus().addListener(ConfigEntry::registerKey);
        MinecraftForge.EVENT_BUS.addListener(ConfigEntry::registerCommand);
    }

    private static void registerKey(RegisterKeyMappingsEvent event) {
        event.register(OPEN);
    }

    private static void registerCommand(RegisterClientCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("mbconfig").executes(context -> {
            // Chat closes after dispatch. Defer opening to the next client tick.
            pendingConnection = Minecraft.getInstance().getConnection();
            return 1;
        }));
    }

    public static void tick(Minecraft client) {
        ClientPacketListener pending = pendingConnection;
        pendingConnection = null;
        if (pending != null && pending == client.getConnection()) openInWorld(client);
        while (OPEN.consumeClick()) openInWorld(client);
    }

    private static void openInWorld(Minecraft client) {
        if (client.player != null && client.level != null && client.screen == null) {
            client.setScreen(new MineBackupConfigScreen(null));
        }
    }
}
