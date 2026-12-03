package com.leafuke.minebackup.client.gui;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.commands.Commands;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.common.NeoForge;

public final class ConfigEntry {
    private static final KeyMapping OPEN = new KeyMapping(
            "minebackup.config.key", InputConstants.UNKNOWN.getValue(), KeyMapping.CATEGORY_MISC);
    private static ClientPacketListener commandConnection;

    private ConfigEntry() {}

    public static void register(IEventBus modEventBus) {
        modEventBus.addListener((RegisterKeyMappingsEvent event) -> event.register(OPEN));
        NeoForge.EVENT_BUS.addListener((RegisterClientCommandsEvent event) ->
                event.getDispatcher().register(Commands.literal("mbconfig").executes(context -> {
                    commandConnection = Minecraft.getInstance().getConnection();
                    return 1;
                })));
    }

    public static void tick(Minecraft client) {
        if (commandConnection != null) {
            ClientPacketListener issuedOn = commandConnection;
            commandConnection = null;
            if (issuedOn == client.getConnection()) openInWorld(client);
        }
        while (OPEN.consumeClick()) openInWorld(client);
    }

    private static void openInWorld(Minecraft client) {
        if (client.player != null && client.level != null && client.screen == null) {
            client.setScreen(new MineBackupConfigScreen(null));
        }
    }
}
