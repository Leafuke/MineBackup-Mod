package com.leafuke.minebackup.command;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.command.ServerCommandSource;
import com.mojang.authlib.GameProfile;
import net.minecraft.server.network.ServerPlayerEntity;

public final class CommandPermissions {
    private static final int REQUIRED_OP_LEVEL = 2;

    private CommandPermissions() {
    }

    public static boolean canUse(ServerCommandSource source, CommandCapability capability) {
        MinecraftServer server = source.getServer();
        if (server == null) {
            return false;
        }
        if (server.isDedicated()) {
            return source.hasPermissionLevel(REQUIRED_OP_LEVEL);
        }
        return canUsePlayer(server, source.getPlayer());
    }

    public static boolean canUsePlayer(MinecraftServer server, ServerPlayerEntity player) {
        if (player == null) {
            return false;
        }
        if (server.isDedicated()) {
            return server.getPermissionLevel(player.getGameProfile()) >= REQUIRED_OP_LEVEL;
        }
        GameProfile owner = server.getHostProfile();
        return owner != null && owner.getId().equals(player.getGameProfile().getId());
    }

    static boolean canUseCurrent(ServerCommandSource source, CommandCapability capability) {
        ServerPlayerEntity player = source.getPlayer();
        return player == null ? canUse(source, capability) : canUsePlayer(source.getServer(), player);
    }

    public static boolean hasAnyAccess(ServerCommandSource source) {
        for (CommandCapability capability : CommandCapability.values()) {
            if (canUse(source, capability)) {
                return true;
            }
        }
        return false;
    }
}
