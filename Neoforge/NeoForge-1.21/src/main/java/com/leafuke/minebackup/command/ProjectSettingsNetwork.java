package com.leafuke.minebackup.command;

import com.leafuke.minebackup.MineBackup;
import com.leafuke.minebackup.interop.InteropClient;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

/** Server-owned project settings. Page responses are correlated to a single screen request. */
public final class ProjectSettingsNetwork {
    private ProjectSettingsNetwork() {}
    public static final UUID NONE = new UUID(0, 0);
    private static final int PAGE_SIZE = 12;
    private static Consumer<View> receiveView = view -> {};

    public record Request(UUID request, UUID session, InteropClient.Selection action, String key, String scope, int page)
            implements CustomPacketPayload {
        public static final Type<Request> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("minebackup", "project_request_v1"));
        static final StreamCodec<RegistryFriendlyByteBuf, Request> CODEC = StreamCodec.of((b, v) -> {
            b.writeUUID(v.request);
            b.writeUUID(v.session);
            b.writeEnum(v.action);
            b.writeUtf(v.key, 2048);
            b.writeUtf(v.scope, 16);
            b.writeVarInt(v.page);
        }, b -> new Request(b.readUUID(), b.readUUID(), b.readEnum(InteropClient.Selection.class), b.readUtf(2048), b.readUtf(16), b.readVarInt()));
        public Type<Request> type() { return TYPE; }
    }

    public record Row(String key, String label, String scope) {}
    public record View(UUID request, UUID session, String code, String detail, boolean manage, boolean fixed,
                       String last, String current, List<Row> rows, int page, int pages) implements CustomPacketPayload {
        public static final Type<View> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("minebackup", "project_settings_v1"));
        static final StreamCodec<RegistryFriendlyByteBuf, View> CODEC = StreamCodec.of((b, v) -> {
            b.writeUUID(v.request);
            b.writeUUID(v.session);
            b.writeUtf(v.code);
            b.writeUtf(v.detail);
            b.writeBoolean(v.manage);
            b.writeBoolean(v.fixed);
            b.writeUtf(v.last);
            b.writeUtf(v.current);
            b.writeCollection(v.rows, (buf, row) -> {
                buf.writeUtf(row.key, 2048);
                buf.writeUtf(row.label);
                buf.writeUtf(row.scope, 16);
            });
            b.writeVarInt(v.page);
            b.writeVarInt(v.pages);
        }, b -> new View(b.readUUID(), b.readUUID(), b.readUtf(), b.readUtf(), b.readBoolean(), b.readBoolean(),
                b.readUtf(), b.readUtf(), readRows(b), b.readVarInt(), b.readVarInt()));

        private static List<Row> readRows(RegistryFriendlyByteBuf buffer) {
            int count = buffer.readVarInt();
            if (count < 0 || count > PAGE_SIZE) throw new io.netty.handler.codec.DecoderException("Invalid project page size");
            var rows = new ArrayList<Row>(count);
            for (int i = 0; i < count; i++)
                rows.add(new Row(buffer.readUtf(2048), buffer.readUtf(), buffer.readUtf(16)));
            return List.copyOf(rows);
        }
        public Type<View> type() { return TYPE; }
    }

    public static void register(RegisterPayloadHandlersEvent event) {
        var registrar = event.registrar("1").optional();
        registrar.playToServer(Request.TYPE, Request.CODEC, ProjectSettingsNetwork::request);
        registrar.playToClient(View.TYPE, View.CODEC,
                (packet, context) -> context.enqueueWork(() -> receiveView.accept(packet)));
    }

    public static void receiveViews(Consumer<View> receiver) {
        receiveView = java.util.Objects.requireNonNull(receiver);
    }

    private static void request(Request packet, IPayloadContext context) {
        context.enqueueWork(() -> handle(packet, context));
    }

    private static void handle(Request packet, IPayloadContext context) {
        if (!(context.player() instanceof ServerPlayer player) || !context.listener().hasChannel(View.TYPE.id())) return;
        var server = player.getServer();
        if (server == null) return;
        var source = player.createCommandSourceStack();
        var link = MineBackup.knotLink().client();
        var world = link.world();
        boolean edit = packet.action != InteropClient.Selection.REFRESH;
        boolean browse = CommandPermissions.canUse(source, CommandCapability.BROWSE);
        if (!browse || edit && !Command.canManageProjects(source)) {
            context.reply(empty(packet, "permission_denied"));
            return;
        }
        if (world == null || edit && !world.session().equals(packet.session)) {
            context.reply(empty(packet, "stale_binding"));
            return;
        }
        link.choose(world, packet.action, packet.key, packet.scope, Command.projectAccess(source, world, false, 0))
                .whenComplete((status, error) -> server.executeIfPossible(() -> {
                    if (server.getPlayerList().getPlayer(player.getUUID()) != player
                            || !context.listener().hasChannel(View.TYPE.id())) return;
                    var current = player.createCommandSourceStack();
                    if (!link.isCurrentWorld(world) || !CommandPermissions.canUse(current, CommandCapability.BROWSE)) {
                        context.reply(empty(packet, "stale_binding"));
                        return;
                    }
                    if (error != null) {
                        context.reply(empty(packet, "unverified"));
                        return;
                    }
                    var choices = status.choices().stream().filter(c -> !c.target().isEmpty()).toList();
                    int pages = Math.max(1, (choices.size() + PAGE_SIZE - 1) / PAGE_SIZE);
                    int page = Math.clamp(packet.page, 0, pages - 1);
                    var rows = new ArrayList<Row>();
                    for (var c : choices.subList(page * PAGE_SIZE, Math.min(choices.size(), (page + 1) * PAGE_SIZE))) {
                        rows.add(new Row(c.key(), c.display(), c.scope()));
                    }
                    var pref = link.preference();
                    var b = link.binding();
                    context.reply(new View(packet.request, world.session(), status.code(), status.detail(),
                            Command.canManageProjects(current), pref.fixed(), pref.fixed() ? pref.pinnedLabel() : pref.label(),
                            b == null || b.id() == null ? "" : b.choice().display(), rows, page, pages));
                }));
    }

    private static View empty(Request packet, String reason) {
        return new View(packet.request, NONE, reason, "", false, false, "", "", List.of(), 0, 1);
    }
}
