package com.leafuke.minebackup.client;

import com.leafuke.minebackup.MineBackup;
import com.leafuke.minebackup.command.ProjectSettingsNetwork;
import com.leafuke.minebackup.command.ProjectSettingsNetwork.Request;
import com.leafuke.minebackup.command.ProjectSettingsNetwork.View;
import net.neoforged.neoforge.client.network.ClientPacketDistributor;
import net.neoforged.neoforge.client.network.event.RegisterClientPayloadHandlersEvent;
import net.neoforged.neoforge.network.registration.NetworkRegistry;
import java.util.UUID;
import com.leafuke.minebackup.client.gui.SettingsPage;
import com.leafuke.minebackup.command.FailureMessages;
import com.leafuke.minebackup.interop.InteropClient;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.layouts.LinearLayout;
import net.minecraft.client.gui.screens.ConfirmLinkScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public final class LinkStatusScreen extends SettingsPage {
    private final Screen previous;
    private String reason;
    private View view;
    private UUID pending;
    private long requestedAt;
    private boolean requested;

    public static void registerNetwork(RegisterClientPayloadHandlersEvent event) {
        event.register(View.TYPE, (reply, context) -> {
            if (Minecraft.getInstance().screen instanceof LinkStatusScreen screen && reply.request().equals(screen.pending)) {
                screen.pending = null;
                screen.view = reply;
                screen.rebuildWidgets();
            }
        });
    }

    private InteropClient.Observation observed;
    private InteropClient.Status routeStatus;

    public LinkStatusScreen(Screen previous, String reason) {
        super(Component.translatable("minebackup.interop.title"));
        this.previous = previous;
        this.reason = reason;
    }

    @Override protected void addBody() {
        if (minecraft.getConnection() != null) {
            if (!canRequest()) {
                label(Component.translatable("minebackup.project.remote_unsupported"));
                return;
            }
            if (!requested) request(InteropClient.Selection.REFRESH, "", 0);
            if (view == null) {
                label(Component.translatable(pending == null ? "minebackup.interop.response_timeout" : "minebackup.project.loading"));
                return;
            }
            addStatus(view.code(), view.detail());
            if (view.session().equals(ProjectSettingsNetwork.NONE)) return;
            if (!view.current().isBlank()) label(Component.translatable("minebackup.project.current", view.current()));
            label(Component.translatable(view.fixed() ? "minebackup.project.fixed" : "minebackup.project.ask", view.last()));
            if (!view.fixed() && !view.last().isBlank()) label(Component.translatable("minebackup.project.last", view.last()));
            if (view.manage()) button(body, contentWidth, Component.translatable("minebackup.project.set_ask"),
                    () -> request(InteropClient.Selection.ASK, "", 0)).active = pending == null;
            for (var row : view.rows()) {
                var name = Component.literal(row.label() + " · ").append(Component.translatable("minebackup.project.scope." + row.scope()));
                label(name);
                if (view.manage()) {
                    button(body, contentWidth, Component.translatable("minebackup.project.use"), () ->
                            request(InteropClient.Selection.SESSION, row.key(), view.page())).active = pending == null;
                    button(body, contentWidth, Component.translatable("minebackup.project.pin"), () ->
                            request(InteropClient.Selection.FIX, row.key(), view.page())).active = pending == null;
                }
            }
            if (view.page() > 0) button(body, contentWidth, Component.translatable("gui.previousPage"), () ->
                    request(InteropClient.Selection.REFRESH, "", view.page() - 1));
            if (view.page() + 1 < view.pages()) button(body, contentWidth, Component.translatable("gui.nextPage"), () ->
                    request(InteropClient.Selection.REFRESH, "", view.page() + 1));
            if (minecraft.hasSingleplayerServer() && MineBackup.knotLink().client().latest() != null)
                label(FailureMessages.observation(MineBackup.knotLink().client().latest()));
            return;
        }
        var link = MineBackup.knotLink().client();
        routeStatus = link.status();
        observed = link.latest();
        addStatus(reason == null ? routeStatus.code() : reason, routeStatus.detail());
        if (observed != null) label(FailureMessages.observation(observed));
        for (var choice : routeStatus.choices()) {
            Component endpoint = Component.literal(choice.endpoint().display() + " · " + choice.label());
            button(body, contentWidth, endpoint, () -> link.select(choice.key()).whenComplete((s, e) -> updated()))
                    .setTooltip(Tooltip.create(endpoint));
        }
    }

    private void addStatus(String code, String detail) {
        if (code.equals("relay_unreachable")) {
            label(FailureMessages.relayUnavailable());
            button(body, contentWidth, FailureMessages.knotLinkDownloadLabel(),
                    () -> ConfirmLinkScreen.confirmLinkNow(this, FailureMessages.KNOTLINK_DOWNLOAD));
        } else {
            label(FailureMessages.status(code, detail));
        }
    }

    @Override protected void addFooter(LinearLayout footer) {
        int w = (contentWidth - 4) / 2;
        button(footer, w, Component.translatable("minebackup.interop.refresh"),
                () -> {
                    if (minecraft.getConnection() != null) request(InteropClient.Selection.REFRESH, "", 0);
                    else MineBackup.knotLink().client().refresh().whenComplete((s, e) -> updated());
                });
        button(footer, w, Component.translatable("gui.back"), this::onClose);
    }

    private boolean canRequest() {
        var connection = minecraft.getConnection();
        return connection != null && NetworkRegistry.hasChannel(connection, Request.TYPE.id());
    }

    private void request(InteropClient.Selection action, String key, int page) {
        if (pending != null || !canRequest()) return;
        pending = UUID.randomUUID();
        requested = true;
        requestedAt = System.nanoTime();
        String scope = view == null ? "" : view.rows().stream().filter(r -> r.key().equals(key))
                .map(ProjectSettingsNetwork.Row::scope).findFirst().orElse("");
        ClientPacketDistributor.sendToServer(new Request(pending, view == null ? ProjectSettingsNetwork.NONE : view.session(), action, key, scope, page));
    }

    @Override public void tick() {
        if (minecraft.getConnection() != null) {
            if (pending != null && System.nanoTime() - requestedAt > java.time.Duration.ofSeconds(30).toNanos()) {
                pending = null;
                view = null;
                rebuildWidgets();
            }
            return;
        }
        var link = MineBackup.knotLink().client();
        if (link.latest() != observed || link.status() != routeStatus) rebuildWidgets();
    }

    private void updated() {
        Minecraft mc = Minecraft.getInstance();
        mc.execute(() -> {
            if (mc.screen == this) {
                reason = null;
                rebuildWidgets();
            }
        });
    }

    @Override public void onClose() {
        minecraft.setScreen(previous);
    }
}
