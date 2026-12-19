package com.leafuke.minebackup.client.gui;

import net.minecraft.client.Minecraft;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.components.*;
import net.minecraft.client.gui.layouts.LinearLayout;
import net.minecraft.client.gui.layouts.FrameLayout;
import net.minecraft.client.gui.layouts.SpacerElement;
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

abstract class EditorScreen extends SettingsPage {
    final Screen parent;
    final IntegratedServer server;
    private final ClientPacketListener connection;
    private final UUID playerId;
    private AtomicBoolean ticket;
    private long deadline;
    private boolean mayLeavePending;
    private Button saveButton;
    private Button closeButton;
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
    abstract void refresh();

    @Override protected final void addBody() {
        if (!notice.getString().isEmpty()) label(notice);
        addFields();
    }

    @Override protected final void addFooter(LinearLayout footer) {
        int w = (contentWidth - 24) / 4;
        Button reset = button(footer, w, tr("defaults"), this::defaults);
        reset.setTooltip(Tooltip.create(tr("defaults.hint")));
        reset.active = !busy() && defaultsAvailable();
        button(footer, w, tr("refresh"), this::refresh).active = !busy();
        footer.addChild(SpacerElement.width(contentWidth - 4 * w - 16));
        closeButton = button(footer, w, Component.translatable("gui.cancel"), this::onClose);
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
        closeButton.setMessage(Component.translatable(mayLeavePending ? "gui.back" : changed ? "gui.cancel" : "gui.done"));
    }

    final void option(Component caption, AbstractWidget control) {
        int labelWidth = contentWidth - control.getWidth() - 12;
        LinearLayout row = body.addChild(LinearLayout.horizontal().spacing(12));
        row.defaultCellSetting().alignVerticallyMiddle();
        FrameLayout left = row.addChild(new FrameLayout(labelWidth, 20));
        Component label = control.active ? caption : caption.copy().withStyle(ChatFormatting.GRAY);
        left.addChild(new MultiLineTextWidget(label, font).setMaxWidth(labelWidth),
                setting -> setting.alignHorizontallyLeft().alignVerticallyMiddle());
        row.addChild(control);
    }

    final int valueWidth() {
        return Math.min(122, contentWidth * 2 / 5);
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
            if (ticket != queued || minecraft.gui.screen() != this || !current()) return;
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
            minecraft.gui.setScreen(null);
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
        if (mayLeavePending || !dirty()) minecraft.gui.setScreen(parent);
        else minecraft.gui.setScreen(new ConfirmScreen(discard -> minecraft.gui.setScreen(current()
                ? (discard ? parent : this) : null), tr("discard"), tr("discard.detail"),
                tr("discard"), tr("keep_editing")));
    }
}
