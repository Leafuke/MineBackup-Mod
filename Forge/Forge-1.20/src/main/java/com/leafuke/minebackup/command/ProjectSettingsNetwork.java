package com.leafuke.minebackup.command;

import com.leafuke.minebackup.MineBackup;
import com.leafuke.minebackup.interop.InteropClient;
import io.netty.handler.codec.DecoderException;
import net.minecraft.network.Connection;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.BiConsumer;

/** Server-owned project settings. Page responses belong to one connection and screen request. */
public final class ProjectSettingsNetwork {
    public static final UUID NONE = new UUID(0, 0);
    private static final int PAGE_SIZE = 12;
    private static ForgeProjectChannel channel;
    private static BiConsumer<Connection, View> clientReceiver;

    private ProjectSettingsNetwork() {}

    public record Request(UUID request, UUID session, InteropClient.Selection action,
                          String key, String scope, int page) {
        void encode(FriendlyByteBuf buffer) {
            buffer.writeUUID(request);
            buffer.writeUUID(session);
            buffer.writeEnum(action);
            buffer.writeUtf(key, 2048);
            buffer.writeUtf(scope, 16);
            buffer.writeVarInt(page);
        }

        static Request decode(FriendlyByteBuf buffer) {
            return new Request(buffer.readUUID(), buffer.readUUID(), buffer.readEnum(InteropClient.Selection.class),
                    buffer.readUtf(2048), buffer.readUtf(16), buffer.readVarInt());
        }
    }

    public record Row(String key, String label, String scope) {}

    public record View(UUID request, UUID session, String code, String detail, boolean manage, boolean fixed,
                       String last, String current, List<Row> rows, int page, int pages) {
        void encode(FriendlyByteBuf buffer) {
            buffer.writeUUID(request);
            buffer.writeUUID(session);
            buffer.writeUtf(code);
            buffer.writeUtf(detail);
            buffer.writeBoolean(manage);
            buffer.writeBoolean(fixed);
            buffer.writeUtf(last);
            buffer.writeUtf(current);
            buffer.writeCollection(rows, (buf, row) -> {
                buf.writeUtf(row.key, 2048);
                buf.writeUtf(row.label);
                buf.writeUtf(row.scope, 16);
            });
            buffer.writeVarInt(page);
            buffer.writeVarInt(pages);
        }

        static View decode(FriendlyByteBuf buffer) {
            return new View(buffer.readUUID(), buffer.readUUID(), buffer.readUtf(), buffer.readUtf(),
                    buffer.readBoolean(), buffer.readBoolean(), buffer.readUtf(), buffer.readUtf(),
                    readRows(buffer), buffer.readVarInt(), buffer.readVarInt());
        }

        private static List<Row> readRows(FriendlyByteBuf buffer) {
            int count = buffer.readVarInt();
            if (count < 0 || count > PAGE_SIZE) {
                throw new DecoderException("Invalid project page size");
            }
            var rows = new ArrayList<Row>(count);
            for (int i = 0; i < count; i++) {
                rows.add(new Row(buffer.readUtf(2048), buffer.readUtf(), buffer.readUtf(16)));
            }
            return List.copyOf(rows);
        }
    }

    public static void register() {
        channel = ForgeProjectChannel.register();
    }

    public static void registerClientReceiver(BiConsumer<Connection, View> receiver) {
        clientReceiver = receiver;
    }

    public static boolean supported(Connection connection) {
        return connection != null && channel.supported(connection);
    }

    public static void request(Connection connection, Request request) {
        if (supported(connection)) channel.request(connection, request);
    }

    static void onView(Connection connection, View packet) {
        var receiver = clientReceiver;
        if (receiver != null) receiver.accept(connection, packet);
    }

    static void onRequest(Connection connection, ServerPlayer player, Request packet) {
        if (player == null || !supported(connection)) return;
        var source = player.createCommandSourceStack();
        var server = source.getServer();
        var link = MineBackup.knotLink().client();
        var world = link.world();
        boolean edit = packet.action != InteropClient.Selection.REFRESH;
        boolean browse = CommandPermissions.canUse(source, CommandCapability.BROWSE);
        if (!browse || edit && !Command.canManageProjects(source)) {
            channel.reply(connection, empty(packet, "permission_denied"));
            return;
        }
        if (world == null || edit && !world.session().equals(packet.session)) {
            channel.reply(connection, empty(packet, "stale_binding"));
            return;
        }
        link.choose(world, packet.action, packet.key, packet.scope,
                Command.projectAccess(source, world, false, 0)).whenComplete((status, error) -> server.execute(() -> {
            if (server.getPlayerList().getPlayer(player.getUUID()) != player || !supported(connection)) return;
            var current = player.createCommandSourceStack();
            if (!link.isCurrentWorld(world) || !CommandPermissions.canUse(current, CommandCapability.BROWSE)) {
                channel.reply(connection, empty(packet, "stale_binding"));
                return;
            }
            if (error != null) {
                channel.reply(connection, empty(packet, "unverified"));
                return;
            }
            var choices = status.choices().stream().filter(choice -> !choice.target().isEmpty()).toList();
            int pages = Math.max(1, (choices.size() + PAGE_SIZE - 1) / PAGE_SIZE);
            int page = Math.max(0, Math.min(packet.page, pages - 1));
            var rows = new ArrayList<Row>();
            for (var choice : choices.subList(page * PAGE_SIZE, Math.min(choices.size(), (page + 1) * PAGE_SIZE))) {
                rows.add(new Row(choice.key(), choice.display(), choice.scope()));
            }
            var preference = link.preference();
            var binding = link.binding();
            channel.reply(connection, new View(packet.request, world.session(), status.code(), status.detail(),
                    Command.canManageProjects(current), preference.fixed(),
                    preference.fixed() ? preference.pinnedLabel() : preference.label(),
                    binding == null || binding.id() == null ? "" : binding.choice().display(),
                    rows, page, pages));
        }));
    }

    private static View empty(Request packet, String reason) {
        return new View(packet.request, NONE, reason, "", false, false, "", "", List.of(), 0, 1);
    }
}
