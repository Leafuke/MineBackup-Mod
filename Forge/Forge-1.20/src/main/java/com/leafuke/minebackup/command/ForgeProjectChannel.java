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

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.function.BiConsumer;
import java.util.function.Function;

/** Adapts Forge 46/47 and 48/49 network registrations to one project settings service. */
interface ForgeProjectChannel {
    String CHANNEL = "minebackup:project_settings_v1";
    int VERSION = 1;
    int REQUEST = 0;
    int VIEW = 1;

    boolean supported(Connection connection);
    void request(Connection connection, Request request);
    void reply(Connection connection, View view);

    static ForgeProjectChannel register() {
        Class<?> builder;
        try {
            builder = Class.forName("net.minecraftforge.network.ChannelBuilder");
        } catch (ClassNotFoundException legacy) {
            return new Legacy();
        }
        try {
            return new Modern(builder);
        } catch (ReflectiveOperationException | IllegalArgumentException exception) {
            throw new IllegalStateException("Cannot initialize the Forge project settings channel", exception);
        }
    }

    final class Legacy implements ForgeProjectChannel {
        private final SimpleChannel channel;

        Legacy() {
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

        @Override public boolean supported(Connection connection) {
            return channel.isRemotePresent(connection);
        }

        @Override public void request(Connection connection, Request request) {
            channel.sendTo(request, connection, NetworkDirection.PLAY_TO_SERVER);
        }

        @Override public void reply(Connection connection, View view) {
            channel.sendTo(view, connection, NetworkDirection.PLAY_TO_CLIENT);
        }
    }

    /** The revised Forge network classes are absent from the minimum SDK. */
    final class Modern implements ForgeProjectChannel {
        private final Object channel;
        private final Method isRemotePresent;
        private final Method send;

        Modern(Class<?> builderType) throws ReflectiveOperationException {
            Method named = builderType.getMethod("named", String.class);
            Method protocol = builderType.getMethod("networkProtocolVersion", int.class);
            Method optional = builderType.getMethod("optional");
            Method simpleChannel = builderType.getMethod("simpleChannel");
            Class<?> channelType = simpleChannel.getReturnType();
            var packet = channelType.getMethod("messageBuilder", Class.class, int.class, NetworkDirection.class);
            Class<?> packetType = packet.getReturnType();
            var encoder = packetType.getMethod("encoder", BiConsumer.class);
            var decoder = packetType.getMethod("decoder", Function.class);
            var consumer = packetType.getMethod("consumerMainThread", BiConsumer.class);
            var add = packetType.getMethod("add");
            Class<?> contextType = Class.forName("net.minecraftforge.event.network.CustomPayloadEvent$Context");
            var getConnection = contextType.getMethod("getConnection");
            var getSender = contextType.getMethod("getSender");
            isRemotePresent = channelType.getMethod("isRemotePresent", Connection.class);
            send = channelType.getMethod("send", Object.class, Connection.class);

            Object builder = named.invoke(null, CHANNEL);
            protocol.invoke(builder, VERSION);
            optional.invoke(builder);
            channel = simpleChannel.invoke(builder);

            Object request = packet.invoke(channel, Request.class, REQUEST, NetworkDirection.PLAY_TO_SERVER);
            encoder.invoke(request, (BiConsumer<Request, FriendlyByteBuf>) Request::encode);
            decoder.invoke(request, (Function<FriendlyByteBuf, Request>) Request::decode);
            consumer.invoke(request, (BiConsumer<Request, Object>) (message, context) ->
                    ProjectSettingsNetwork.onRequest((Connection) invoke(getConnection, context),
                            (ServerPlayer) invoke(getSender, context), message));
            add.invoke(request);
            Object view = packet.invoke(channel, View.class, VIEW, NetworkDirection.PLAY_TO_CLIENT);
            encoder.invoke(view, (BiConsumer<View, FriendlyByteBuf>) View::encode);
            decoder.invoke(view, (Function<FriendlyByteBuf, View>) View::decode);
            consumer.invoke(view, (BiConsumer<View, Object>) (message, context) ->
                    ProjectSettingsNetwork.onView((Connection) invoke(getConnection, context), message));
            add.invoke(view);
        }

        @Override public boolean supported(Connection connection) {
            return (Boolean) invoke(isRemotePresent, channel, connection);
        }

        @Override public void request(Connection connection, Request request) {
            invoke(send, channel, request, connection);
        }

        @Override public void reply(Connection connection, View view) {
            invoke(send, channel, view, connection);
        }

        private static Object invoke(Method method, Object receiver, Object... args) {
            try {
                return method.invoke(receiver, args);
            } catch (IllegalAccessException exception) {
                throw new IllegalStateException("Cannot access Forge network method " + method.getName(), exception);
            } catch (InvocationTargetException exception) {
                throw new IllegalStateException("Forge network method failed: " + method.getName(), exception.getCause());
            }
        }
    }
}
