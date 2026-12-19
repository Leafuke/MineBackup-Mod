package com.leafuke.minebackup.client.gui;

import net.minecraft.client.MinecraftClient;
import net.minecraft.util.Formatting;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.MultilineTextWidget;
import net.minecraft.client.gui.tooltip.Tooltip;
import net.minecraft.client.gui.widget.ClickableWidget;
import net.minecraft.client.gui.widget.DirectionalLayoutWidget;
import net.minecraft.client.gui.widget.SimplePositioningWidget;
import net.minecraft.client.gui.widget.EmptyWidget;
import net.minecraft.client.gui.screen.ConfirmScreen;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.text.Text;
import net.minecraft.server.network.ServerPlayerEntity;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.RejectedExecutionException;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Function;

abstract class EditorScreen extends SettingsPage {
    final Screen parent;
    final IntegratedServer server;
    private final ClientPlayNetworkHandler connection;
    private final UUID playerId;
    private AtomicBoolean ticket;
    private long deadline;
    private boolean mayLeavePending;
    private ButtonWidget saveButton;
    private ButtonWidget closeButton;
    Text notice = Text.empty();

    EditorScreen(Screen parent, String title) {
        super(tr(title));
        this.parent = parent;
        MinecraftClient client = MinecraftClient.getInstance();
        server = client.getServer();
        connection = client.getNetworkHandler();
        playerId = client.player == null ? null : client.player.getUuid();
    }

    static Text tr(String key, Object... args) {
        return Text.translatable("minebackup.config." + key, args);
    }

    abstract void addFields();
    abstract boolean dirty();
    abstract boolean canSave();
    abstract void save();
    abstract void defaults();
    abstract void refresh();

    @Override protected final void addBody() {
        if (!notice.getString().isEmpty()) label(notice);
        addFields();
    }

    @Override protected final void addFooter(DirectionalLayoutWidget footer) {
        int w = (contentWidth - 24) / 4;
        ButtonWidget reset = button(footer, w, tr("defaults"), this::defaults);
        reset.setTooltip(Tooltip.of(tr("defaults.hint")));
        reset.active = !busy() && defaultsAvailable();
        button(footer, w, tr("refresh"), this::refresh).active = !busy();
        footer.add(EmptyWidget.ofWidth(contentWidth - 4 * w - 16));
        closeButton = button(footer, w, Text.translatable("gui.cancel"), this::close);
        closeButton.active = !busy() || mayLeavePending;
        saveButton = button(footer, w, tr("save"), this::save);
        updateSave();
    }

    boolean defaultsAvailable() { return true; }
    final boolean busy() { return ticket != null; }
    final void updateSave() {
        if (saveButton == null) return;
        boolean changed = dirty();
        saveButton.active = !busy() && changed && canSave();
        closeButton.setMessage(Text.translatable(mayLeavePending ? "gui.back" : changed ? "gui.cancel" : "gui.done"));
    }

    final void option(Text caption, ClickableWidget control) {
        int labelWidth = contentWidth - control.getWidth() - 12;
        DirectionalLayoutWidget row = body.add(DirectionalLayoutWidget.horizontal().spacing(12));
        row.getMainPositioner().alignVerticalCenter();
        SimplePositioningWidget left = row.add(new SimplePositioningWidget(labelWidth, 20));
        Text label = control.active ? caption : caption.copy().formatted(Formatting.GRAY);
        left.add(new MultilineTextWidget(label, textRenderer).setMaxWidth(labelWidth),
                setting -> setting.alignLeft().alignVerticalCenter());
        row.add(control);
    }

    final int valueWidth() {
        return Math.min(122, contentWidth * 2 / 5);
    }

    final boolean current() {
        return client.getNetworkHandler() == connection && client.getServer() == server
                && java.util.Objects.equals(playerId, client.player == null ? null : client.player.getUuid());
    }

    /** The queued action belongs only to this screen and this particular local server. */
    final <T> void onServer(Function<ServerPlayerEntity, T> work, Consumer<T> done) {
        if (busy() || !current() || server == null || playerId == null) return;
        AtomicBoolean queued = new AtomicBoolean(true);
        ticket = queued;
        deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        mayLeavePending = false;
        notice = tr("pending");
        clearAndInit();
        CompletableFuture<T> future;
        try {
            future = server.submit(() -> {
                if (!queued.compareAndSet(true, false) || !server.isRunning()) return null;
                ServerPlayerEntity player = server.getPlayerManager().getPlayer(playerId);
                return player == null ? null : work.apply(player);
            });
        } catch (RejectedExecutionException e) {
            future = CompletableFuture.failedFuture(e);
        }
        future.whenCompleteAsync((result, error) -> {
            if (ticket != queued || client.currentScreen != this || !current()) return;
            ticket = null;
            mayLeavePending = false;
            if (error != null || result == null) {
                notice = tr("context_changed");
                clearAndInit();
            } else {
                notice = Text.empty();
                done.accept(result);
            }
        }, client);
    }

    @Override public void tick() {
        if (!current()) {
            client.setScreen(null);
            return;
        }
        if (ticket != null && !mayLeavePending && System.nanoTime() >= deadline) {
            if (ticket.compareAndSet(true, false)) {
                ticket = null;
                notice = tr("context_changed");
            } else {
                // Already executing: leaving dismisses the UI, not the server-side operation.
                mayLeavePending = true;
                notice = tr("still_pending");
            }
            clearAndInit();
        }
    }

    @Override public void removed() {
        if (ticket != null) ticket.set(false);
        ticket = null;
        mayLeavePending = false;
    }

    @Override public boolean shouldPause() { return false; }

    @Override public void close() {
        if (busy() && !mayLeavePending) return;
        if (mayLeavePending || !dirty()) client.setScreen(parent);
        else client.setScreen(new ConfirmScreen(discard -> client.setScreen(current()
                ? (discard ? parent : this) : null), tr("discard"), tr("discard.detail"),
                tr("discard"), tr("keep_editing")));
    }
}
