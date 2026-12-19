package com.leafuke.minebackup.command;

import com.leafuke.minebackup.MineBackup;
import com.leafuke.minebackup.interop.InteropClient;
import io.netty.handler.codec.DecoderException;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Server-owned project settings. Page responses are correlated to a single screen request. */
public final class ProjectSettingsNetwork {
    private ProjectSettingsNetwork() {}
    public static final UUID NONE = new UUID(0, 0);
    private static final int PAGE_SIZE = 12;

    public record Request(UUID request, UUID session, InteropClient.Selection action, String key, String scope, int page)
            implements CustomPacketPayload {
        public static final Type<Request> TYPE = new Type<>(Identifier.fromNamespaceAndPath("minebackup", "project_request_v1"));
        static final StreamCodec<RegistryFriendlyByteBuf, Request> CODEC = StreamCodec.of((b, v) -> {
            b.writeUUID(v.request);
            b.writeUUID(v.session);
            b.writeVarInt(v.action.ordinal());
            b.writeUtf(v.key, 2048);
            b.writeUtf(v.scope, 16);
            b.writeVarInt(v.page);
        }, b -> new Request(b.readUUID(), b.readUUID(), readSelection(b), b.readUtf(2048), b.readUtf(16), b.readVarInt()));

        private static InteropClient.Selection readSelection(RegistryFriendlyByteBuf buffer) {
            int ordinal = buffer.readVarInt();
            var actions = InteropClient.Selection.values();
            if (ordinal < 0 || ordinal >= actions.length) throw new DecoderException("Invalid project selection action");
            return actions[ordinal];
        }

        public Type<Request> type() { return TYPE; }
    }

    public record Row(String key, String label, String scope) {}
    public record View(UUID request, UUID session, String code, String detail, boolean manage, boolean fixed,
                       String last, String current, List<Row> rows, int page, int pages) implements CustomPacketPayload {
        public static final Type<View> TYPE = new Type<>(Identifier.fromNamespaceAndPath("minebackup", "project_settings_v1"));
        static final StreamCodec<RegistryFriendlyByteBuf, View> CODEC = StreamCodec.of((b, v) -> {
            b.writeUUID(v.request);
            b.writeUUID(v.session);
            b.writeUtf(v.code);
            b.writeUtf(v.detail);
            b.writeBoolean(v.manage);
            b.writeBoolean(v.fixed);
            b.writeUtf(v.last);
            b.writeUtf(v.current);
            b.writeVarInt(v.rows.size());
            for (Row row : v.rows) {
                b.writeUtf(row.key, 2048);
                b.writeUtf(row.label);
                b.writeUtf(row.scope, 16);
            }
            b.writeVarInt(v.page);
            b.writeVarInt(v.pages);
        }, b -> new View(b.readUUID(), b.readUUID(), b.readUtf(), b.readUtf(), b.readBoolean(), b.readBoolean(),
                b.readUtf(), b.readUtf(), readRows(b), b.readVarInt(), b.readVarInt()));

        private static List<Row> readRows(RegistryFriendlyByteBuf buffer) {
            int count = buffer.readVarInt();
            if (count < 0 || count > PAGE_SIZE) throw new DecoderException("Invalid project page size");
            var rows = new ArrayList<Row>(count);
            for (int i = 0; i < count; i++)
                rows.add(new Row(buffer.readUtf(2048), buffer.readUtf(), buffer.readUtf(16)));
            return List.copyOf(rows);
        }
        public Type<View> type() { return TYPE; }
    }

    public static void register() {
        PayloadTypeRegistry.serverboundPlay().register(Request.TYPE, Request.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(View.TYPE, View.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(Request.TYPE, (packet, context) -> {
            var player = context.player();
            if (!ServerPlayNetworking.canSend(player, View.TYPE)) return;
            var source = player.createCommandSourceStack();
            var link = MineBackup.knotLink().client();
            var world = link.world();
            boolean edit = packet.action != InteropClient.Selection.REFRESH;
            boolean browse = CommandPermissions.canUse(source, CommandCapability.BROWSE);
            if (!browse || edit && !Command.canManageProjects(source)) {
                ServerPlayNetworking.send(player, empty(packet, "permission_denied"));
                return;
            }
            if (world == null || edit && !world.session().equals(packet.session)) {
                ServerPlayNetworking.send(player, empty(packet, "stale_binding"));
                return;
            }
            link.choose(world, packet.action, packet.key, packet.scope, Command.projectAccess(source, world, false, 0)).whenComplete((status, error) -> context.server().execute(() -> {
                if (context.server().getPlayerList().getPlayer(player.getUUID()) != player) return;
                var current = player.createCommandSourceStack();
                if (!link.isCurrentWorld(world) || !CommandPermissions.canUse(current, CommandCapability.BROWSE)) {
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
                        Command.canManageProjects(current), pref.fixed(), pref.fixed() ? pref.pinnedLabel() : pref.label(), b == null || b.id() == null ? "" : b.choice().display(),
                        rows, page, pages));
            }));
        });
    }

    private static View empty(Request packet, String reason) {
        return new View(packet.request, NONE, reason, "", false, false, "", "", List.of(), 0, 1);
    }
}
