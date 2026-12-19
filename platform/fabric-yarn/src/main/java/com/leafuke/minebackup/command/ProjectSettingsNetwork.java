package com.leafuke.minebackup.command;

import com.leafuke.minebackup.MineBackup;
import com.leafuke.minebackup.interop.InteropClient;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.TimeUnit;

/** Server-owned project settings. Page responses are correlated to a single screen request. */
public final class ProjectSettingsNetwork {
    private ProjectSettingsNetwork() {}
    public static final UUID NONE = new UUID(0, 0);
    private static final int PAGE_SIZE = 12;

    public record Request(UUID request, UUID session, InteropClient.Selection action, String key, String scope, int page)
            implements CustomPayload {
        public static final Id<Request> TYPE = new Id<>(Identifier.of("minebackup", "project_request_v1"));
        static final PacketCodec<RegistryByteBuf, Request> CODEC = PacketCodec.ofStatic((b, v) -> {
            b.writeUuid(v.request);
            b.writeUuid(v.session);
            b.writeEnumConstant(v.action);
            b.writeString(v.key, 2048);
            b.writeString(v.scope, 16);
            b.writeVarInt(v.page);
        }, b -> new Request(b.readUuid(), b.readUuid(), b.readEnumConstant(InteropClient.Selection.class), b.readString(2048), b.readString(16), b.readVarInt()));
        public Id<Request> getId() { return TYPE; }
    }

    public record Row(String key, String label, String scope) {}
    public record View(UUID request, UUID session, String code, String detail, boolean manage, boolean fixed,
                       String last, String current, List<Row> rows, int page, int pages) implements CustomPayload {
        public static final Id<View> TYPE = new Id<>(Identifier.of("minebackup", "project_settings_v1"));
        static final PacketCodec<RegistryByteBuf, View> CODEC = PacketCodec.ofStatic((b, v) -> {
            b.writeUuid(v.request);
            b.writeUuid(v.session);
            b.writeString(v.code);
            b.writeString(v.detail);
            b.writeBoolean(v.manage);
            b.writeBoolean(v.fixed);
            b.writeString(v.last);
            b.writeString(v.current);
            b.writeCollection(v.rows, (buf, row) -> {
                buf.writeString(row.key, 2048);
                buf.writeString(row.label);
                buf.writeString(row.scope, 16);
            });
            b.writeVarInt(v.page);
            b.writeVarInt(v.pages);
        }, b -> new View(b.readUuid(), b.readUuid(), b.readString(), b.readString(), b.readBoolean(), b.readBoolean(),
                b.readString(), b.readString(), readRows(b), b.readVarInt(), b.readVarInt()));

        private static List<Row> readRows(RegistryByteBuf buffer) {
            int count = buffer.readVarInt();
            if (count < 0 || count > PAGE_SIZE) throw new io.netty.handler.codec.DecoderException("Invalid project page size");
            var rows = new ArrayList<Row>(count);
            for (int i = 0; i < count; i++)
                rows.add(new Row(buffer.readString(2048), buffer.readString(), buffer.readString(16)));
            return List.copyOf(rows);
        }
        public Id<View> getId() { return TYPE; }
    }

    public static void register() {
        PayloadTypeRegistry.playC2S().register(Request.TYPE, Request.CODEC);
        PayloadTypeRegistry.playS2C().register(View.TYPE, View.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(Request.TYPE, (packet, context) -> {
            var player = context.player();
            var server = context.server();
            if (!ServerPlayNetworking.canSend(player, View.TYPE)) return;
            var link = MineBackup.knotLink().client();
            var world = link.world();
            boolean edit = packet.action != InteropClient.Selection.REFRESH;
            if (!CommandPermissions.canUsePlayer(server, player)) {
                ServerPlayNetworking.send(player, empty(packet, "permission_denied"));
                return;
            }
            if (world == null || edit && !world.session().equals(packet.session)) {
                ServerPlayNetworking.send(player, empty(packet, "stale_binding"));
                return;
            }
            Callable<Boolean> access = () -> server.submit(() -> link.isCurrentWorld(world)
                    && server.getPlayerManager().getPlayer(player.getUuid()) == player
                    && CommandPermissions.canUsePlayer(server, player)).get(5, TimeUnit.SECONDS);
            link.choose(world, packet.action, packet.key, packet.scope, access).whenComplete((status, error) -> server.execute(() -> {
                if (server.getPlayerManager().getPlayer(player.getUuid()) != player) return;
                if (!link.isCurrentWorld(world) || !CommandPermissions.canUsePlayer(server, player)) {
                    ServerPlayNetworking.send(player, empty(packet, "stale_binding"));
                    return;
                }
                if (error != null) { ServerPlayNetworking.send(player, empty(packet, "unverified")); return; }
                var choices = status.choices().stream().filter(c -> !c.target().isEmpty()).toList();
                int pages = Math.max(1, (choices.size() + PAGE_SIZE - 1) / PAGE_SIZE);
                int page = Math.clamp(packet.page, 0, pages - 1);
                var rows = new ArrayList<Row>();
                for (var c : choices.subList(page * PAGE_SIZE, Math.min(choices.size(), (page + 1) * PAGE_SIZE))) {
                    rows.add(new Row(c.key(), c.display(), c.scope()));
                }
                var pref = link.preference();
                var b = link.binding();
                ServerPlayNetworking.send(player, new View(packet.request, world.session(), status.code(), status.detail(),
                        true, pref.fixed(), pref.fixed() ? pref.pinnedLabel() : pref.label(), b == null || b.id() == null ? "" : b.choice().display(),
                        rows, page, pages));
            }));
        });
    }

    private static View empty(Request packet, String reason) {
        return new View(packet.request, NONE, reason, "", false, false, "", "", List.of(), 0, 1);
    }
}
