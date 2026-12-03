package com.leafuke.minebackup.client;

import com.leafuke.minebackup.MineBackup;
import com.leafuke.minebackup.command.ProjectSettingsNetwork;
import com.leafuke.minebackup.command.ProjectSettingsNetwork.Request;
import com.leafuke.minebackup.command.ProjectSettingsNetwork.View;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import java.util.UUID;
import com.leafuke.minebackup.client.gui.SettingsPage;
import com.leafuke.minebackup.command.FailureMessages;
import com.leafuke.minebackup.interop.InteropClient;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.tooltip.Tooltip;
import net.minecraft.client.gui.widget.DirectionalLayoutWidget;
import net.minecraft.client.gui.screen.ConfirmLinkScreen;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;

public final class LinkStatusScreen extends SettingsPage {
    private final Screen previous;
    private String reason;
    private View view;
    private UUID pending;
    private long requestedAt;
    private boolean requested;

    public static void registerNetwork() {
        ClientPlayNetworking.registerGlobalReceiver(View.TYPE, (reply, context) -> {
            if (context.client().currentScreen instanceof LinkStatusScreen screen && reply.request().equals(screen.pending)) {
                screen.pending = null;
                screen.view = reply;
                screen.clearAndInit();
            }
        });
    }

    private InteropClient.Observation observed;
    private InteropClient.Status routeStatus;

    public LinkStatusScreen(Screen previous, String reason) {
        super(Text.translatable("minebackup.interop.title"));
        this.previous = previous;
        this.reason = reason;
    }

    @Override protected void addBody() {
        if (client.getNetworkHandler() != null) {
            if (!ClientPlayNetworking.canSend(Request.TYPE)) {
                label(Text.translatable("minebackup.project.remote_unsupported"));
                return;
            }
            if (!requested) request(InteropClient.Selection.REFRESH, "", 0);
            if (view == null) {
                label(Text.translatable(pending == null ? "minebackup.interop.response_timeout" : "minebackup.project.loading"));
                return;
            }
            addStatus(view.code(), view.detail());
            if (view.session().equals(ProjectSettingsNetwork.NONE)) return;
            if (!view.current().isBlank()) label(Text.translatable("minebackup.project.current", view.current()));
            label(Text.translatable(view.fixed() ? "minebackup.project.fixed" : "minebackup.project.ask", view.last()));
            if (!view.fixed() && !view.last().isBlank()) label(Text.translatable("minebackup.project.last", view.last()));
            if (view.manage()) button(body, contentWidth, Text.translatable("minebackup.project.set_ask"),
                    () -> request(InteropClient.Selection.ASK, "", 0)).active = pending == null;
            for (var row : view.rows()) {
                var name = Text.literal(row.label() + " · ").append(Text.translatable("minebackup.project.scope." + row.scope()));
                label(name);
                if (view.manage()) {
                    button(body, contentWidth, Text.translatable("minebackup.project.use"), () ->
                            request(InteropClient.Selection.SESSION, row.key(), view.page())).active = pending == null;
                    button(body, contentWidth, Text.translatable("minebackup.project.pin"), () ->
                            request(InteropClient.Selection.FIX, row.key(), view.page())).active = pending == null;
                }
            }
            if (view.page() > 0) button(body, contentWidth, Text.translatable("gui.previousPage"), () ->
                    request(InteropClient.Selection.REFRESH, "", view.page() - 1));
            if (view.page() + 1 < view.pages()) button(body, contentWidth, Text.translatable("gui.nextPage"), () ->
                    request(InteropClient.Selection.REFRESH, "", view.page() + 1));
            if (client.isIntegratedServerRunning() && MineBackup.knotLink().client().latest() != null)
                label(FailureMessages.observation(MineBackup.knotLink().client().latest()));
            return;
        }
        var link = MineBackup.knotLink().client();
        routeStatus = link.status();
        observed = link.latest();
        addStatus(reason == null ? routeStatus.code() : reason, routeStatus.detail());
        if (observed != null) label(FailureMessages.observation(observed));
        for (var choice : routeStatus.choices()) {
            Text endpoint = Text.literal(choice.endpoint().display() + " · " + choice.label());
            button(body, contentWidth, endpoint, () -> link.select(choice.key()).whenComplete((s, e) -> updated()))
                    .setTooltip(Tooltip.of(endpoint));
        }
    }

    private void addStatus(String code, String detail) {
        if (code.equals("relay_unreachable")) {
            label(FailureMessages.relayUnavailable());
            button(body, contentWidth, FailureMessages.knotLinkDownloadLabel(),
                    () -> ConfirmLinkScreen.open(this, FailureMessages.KNOTLINK_DOWNLOAD));
        } else {
            label(FailureMessages.status(code, detail));
        }
    }

    @Override protected void addFooter(DirectionalLayoutWidget footer) {
        int w = (contentWidth - 4) / 2;
        button(footer, w, Text.translatable("minebackup.interop.refresh"),
                () -> {
                    if (client.getNetworkHandler() != null) request(InteropClient.Selection.REFRESH, "", 0);
                    else MineBackup.knotLink().client().refresh().whenComplete((s, e) -> updated());
                });
        button(footer, w, Text.translatable("gui.back"), this::close);
    }

    private void request(InteropClient.Selection action, String key, int page) {
        if (pending != null || !ClientPlayNetworking.canSend(Request.TYPE)) return;
        pending = UUID.randomUUID();
        requested = true;
        requestedAt = System.nanoTime();
        String scope = view == null ? "" : view.rows().stream().filter(r -> r.key().equals(key))
                .map(ProjectSettingsNetwork.Row::scope).findFirst().orElse("");
        ClientPlayNetworking.send(new Request(pending, view == null ? ProjectSettingsNetwork.NONE : view.session(), action, key, scope, page));
    }

    @Override public void tick() {
        if (client.getNetworkHandler() != null) {
            if (pending != null && System.nanoTime() - requestedAt > java.time.Duration.ofSeconds(30).toNanos()) {
                pending = null;
                view = null;
                clearAndInit();
            }
            return;
        }
        var link = MineBackup.knotLink().client();
        if (link.latest() != observed || link.status() != routeStatus) clearAndInit();
    }

    private void updated() {
        MinecraftClient mc = MinecraftClient.getInstance();
        mc.execute(() -> {
            if (mc.currentScreen == this) {
                reason = null;
                clearAndInit();
            }
        });
    }

    @Override public void close() {
        client.setScreen(previous);
    }
}
