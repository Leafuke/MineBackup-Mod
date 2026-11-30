package com.leafuke.minebackup.client.gui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.*;
import net.minecraft.client.gui.layouts.LinearLayout;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.RejectedExecutionException;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Function;

abstract class EditorScreen extends Screen {
    final Screen parent;
    final IntegratedServer server;
    private final ClientPacketListener connection;
    private final UUID playerId;
    private AtomicBoolean ticket;
    private long deadline;
    private boolean mayLeavePending;
    LinearLayout body;
    ScrollableLayout scroll;
    int contentWidth;
    Button saveButton;
    Component notice = Component.empty();

    EditorScreen(Screen parent, String title) {
        super(tr(title));
        this.parent = parent;
        Minecraft client = Minecraft.getInstance();
        server = client.getSingleplayerServer();
        connection = client.getConnection();
        playerId = client.player == null ? null : client.player.getUUID();
    }

    static Component tr(String key, Object... args) {
        return Component.translatable("minebackup.config." + key, args);
    }

    abstract void addFields();
    abstract boolean dirty();
    abstract boolean canSave();
    abstract void save();
    abstract void defaults();

    @Override protected final void init() {
        contentWidth = Math.min(340, width - 36);
        body = LinearLayout.vertical().spacing(4);
        addRenderableWidget(new StringWidget(0, 4, width, 16, title, font));
        if (!notice.getString().isEmpty()) label(notice);
        addFields();
        scroll = new ScrollableLayout(minecraft, body, Math.max(24, height - 56));
        scroll.arrangeElements();
        scroll.setX((width - scroll.getWidth()) / 2);
        scroll.setY(22);
        scroll.visitWidgets(this::addRenderableWidget);
        int w = Math.min(112, (width - 16) / 3);
        int x = (width - 3 * w - 8) / 2;
        footer(x, w, tr("defaults"), this::defaults).active = !busy() && defaultsAvailable();
        footer(x + w + 4, w, Component.translatable(mayLeavePending ? "gui.back" : "gui.cancel"),
                this::onClose).active = !busy() || mayLeavePending;
        saveButton = footer(x + 2 * w + 8, w, tr("save"), this::save);
        updateSave();
    }

    boolean defaultsAvailable() { return true; }
    final boolean busy() { return ticket != null; }
    final void updateSave() {
        if (saveButton != null) saveButton.active = !busy() && canSave();
    }

    final void label(Component text) {
        body.addChild(new MultiLineTextWidget(text, font).setMaxWidth(contentWidth));
    }

    final Button action(Component text, Runnable run) {
        Button button = body.addChild(Button.builder(text, b -> run.run()).width(contentWidth).build());
        button.active = !busy();
        return button;
    }

    private Button footer(int x, int w, Component text, Runnable run) {
        return addRenderableWidget(Button.builder(text, b -> run.run()).bounds(x, height - 25, w, 20).build());
    }

    final boolean current() {
        return minecraft.getConnection() == connection && minecraft.getSingleplayerServer() == server
                && java.util.Objects.equals(playerId, minecraft.player == null ? null : minecraft.player.getUUID());
    }

    /** The queued action belongs only to this screen and this particular local server. */
    final <T> void onServer(Function<ServerPlayer, T> work, Consumer<T> done) {
        if (busy() || !current() || server == null || playerId == null) return;
        AtomicBoolean queued = new AtomicBoolean(true);
        ticket = queued;
        deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        mayLeavePending = false;
        notice = tr("pending");
        rebuildWidgets();
        CompletableFuture<T> future;
        try {
            future = server.submit(() -> {
                if (!queued.compareAndSet(true, false) || !server.isRunning()) return null;
                ServerPlayer player = server.getPlayerList().getPlayer(playerId);
                return player == null ? null : work.apply(player);
            });
        } catch (RejectedExecutionException e) {
            future = CompletableFuture.failedFuture(e);
        }
        future.whenCompleteAsync((result, error) -> {
            if (ticket != queued || minecraft.screen != this || !current()) return;
            ticket = null;
            mayLeavePending = false;
            if (error != null || result == null) {
                notice = tr("context_changed");
                rebuildWidgets();
            } else {
                notice = Component.empty();
                done.accept(result);
            }
        }, minecraft);
    }

    @Override public void tick() {
        if (!current()) {
            minecraft.setScreen(null);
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
            rebuildWidgets();
        }
    }

    @Override public void removed() {
        if (ticket != null) ticket.set(false);
        ticket = null;
        mayLeavePending = false;
    }

    @Override public boolean isPauseScreen() { return false; }

    @Override public void onClose() {
        if (busy() && !mayLeavePending) return;
        if (mayLeavePending || !dirty()) minecraft.setScreen(parent);
        else minecraft.setScreen(new ConfirmScreen(discard -> minecraft.setScreen(current()
                ? (discard ? parent : this) : null), tr("discard"), tr("discard.detail"),
                tr("discard"), tr("keep_editing")));
    }
}
