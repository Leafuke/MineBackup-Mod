package com.leafuke.minebackup.command;

import com.leafuke.minebackup.command.ProjectSettingsNetwork.Request;
import com.leafuke.minebackup.command.ProjectSettingsNetwork.View;
import net.minecraft.network.Connection;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.simple.SimpleChannel;

final class ForgeProjectChannel {
    private static final String CHANNEL = "minebackup:project_settings_v1";
    private static final int VERSION = 1;
    private static final int REQUEST = 0;
    private static final int VIEW = 1;

    static ForgeProjectChannel register() {
        return new ForgeProjectChannel();
    }

    private final SimpleChannel channel;

    private ForgeProjectChannel() {
        String version = Integer.toString(VERSION);
        var accepts = NetworkRegistry.acceptMissingOr(version);
        channel = NetworkRegistry.newSimpleChannel(new ResourceLocation(CHANNEL), () -> version, accepts, accepts);
        channel.messageBuilder(Request.class, REQUEST, NetworkDirection.PLAY_TO_SERVER)
                .encoder(Request::encode).decoder(Request::decode)
                .consumerMainThread((request, context) -> {
                    var received = context.get();
                    ProjectSettingsNetwork.onRequest(received.getNetworkManager(), received.getSender(), request);
                }).add();
        channel.messageBuilder(View.class, VIEW, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(View::encode).decoder(View::decode)
                .consumerMainThread((view, context) ->
                        ProjectSettingsNetwork.onView(context.get().getNetworkManager(), view)).add();
    }

    boolean supported(Connection connection) {
        return channel.isRemotePresent(connection);
    }

    void request(Connection connection, Request request) {
        channel.sendTo(request, connection, NetworkDirection.PLAY_TO_SERVER);
    }

    void reply(Connection connection, View view) {
        channel.sendTo(view, connection, NetworkDirection.PLAY_TO_CLIENT);
    }
}
