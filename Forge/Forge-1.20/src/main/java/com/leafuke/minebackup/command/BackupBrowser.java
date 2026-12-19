package com.leafuke.minebackup.command;

import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import com.leafuke.minebackup.MineBackup;
import com.leafuke.minebackup.api.v2.*;
import com.leafuke.minebackup.interop.InteropClient;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.*;
import net.minecraft.network.chat.*;
import net.minecraft.server.level.ServerPlayer;
import java.time.Duration;
import java.time.ZoneId;
import java.util.*;
import java.util.function.Consumer;

final class BackupBrowser {
    private record Action(CommandCapability permission, Runnable run) {}
    private static final Map<Object, Menu> menus = new HashMap<>();

    private static final class Menu {
        final UUID id = UUID.randomUUID();
        final long expires = System.nanoTime() + Duration.ofMinutes(2).toNanos();
        final CommandSourceStack source;
        final InteropClient.Binding binding;
        final boolean uploadOnly;
        final List<Action> actions = new ArrayList<>();
        BackupView view;
        Optional<BranchRef> branch = Optional.empty();

        Menu(CommandSourceStack source, boolean uploadOnly) {
            this.source = source;
            this.binding = MineBackup.knotLink().client().binding();
            this.uploadOnly = uploadOnly;
        }
        CommandCapability permission() { return uploadOnly ? CommandCapability.CLOUD_UPLOAD : CommandCapability.BROWSE; }
        boolean live() {
            return menus.get(Command.ticketOwner(source)) == this && System.nanoTime() < expires
                    && Command.canSeeCurrentCatalog(source, binding, permission());
        }
        MutableComponent button(Component label, CommandCapability permission, Runnable run) {
            int index = actions.size();
            actions.add(new Action(permission, run));
            var cmd = "/mb backup-action " + id + " " + index;
            var link = Component.empty().append(label).withStyle(style -> style.withColor(ChatFormatting.AQUA)
                    .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, cmd)));
            if (source.getPlayer() == null) link.append(" (" + cmd + ")");
            return link;
        }
    }

    static void registerCleanup() {
        MinecraftForge.EVENT_BUS.addListener((TickEvent.ServerTickEvent event) -> {
            if (event.phase != TickEvent.Phase.END) return;
            var server = event.getServer();
            menus.entrySet().removeIf(e ->
                System.nanoTime() >= e.getValue().expires || e.getValue().binding != MineBackup.knotLink().client().binding()
                || e.getKey() instanceof ServerPlayer p && server.getPlayerList().getPlayer(p.getUUID()) != p);
        });
        MinecraftForge.EVENT_BUS.addListener((ServerStoppingEvent event) -> menus.clear());
    }

    static LiteralArgumentBuilder<CommandSourceStack> actions() {
        return Commands.literal("backup-action").then(Commands.argument("ticket", StringArgumentType.word())
                .then(Commands.argument("choice", IntegerArgumentType.integer(0))
                        .executes(c -> act(c.getSource(), StringArgumentType.getString(c, "ticket"),
                                IntegerArgumentType.getInteger(c, "choice")))));
    }

    private static int act(CommandSourceStack source, String ticket, int index) {
        var menu = menus.get(Command.ticketOwner(source));
        if (menu == null || !menu.live() || !menu.id.toString().equals(ticket)
                || index >= menu.actions.size()) { source.sendFailure(tr("stale")); return 0; }
        var action = menu.actions.get(index);
        if (!Command.canSeeCurrentCatalog(source, menu.binding, action.permission())) { source.sendFailure(tr("stale")); return 0; }
        // Consume all siblings before any asynchronous revalidation.
        menu.actions.clear();
        var old = menu.view;
        query(menu, fresh -> {
            if (!old.equals(fresh) || !Command.canSeeCurrentCatalog(source, menu.binding, action.permission())) {
                source.sendFailure(tr("stale")); return;
            }
            action.run().run();
        });
        return 1;
    }

    static int open(CommandSourceStack source, boolean uploadOnly, int page) {
        var menu = new Menu(source, uploadOnly);
        menus.put(Command.ticketOwner(source), menu);
        if (uploadOnly && !CloudCommands.available(menu.binding,"cloudUpload")) {
            source.sendFailure(tr("unavailable")); return 0;
        }
        query(menu, view -> show(menu, view, page));
        return 1;
    }

    private static void query(Menu menu, Consumer<BackupView> completed) {
        MineBackup.api().listBackupView(Command.callerId(menu.source), menu.branch).whenComplete((view, error) ->
            menu.source.getServer().executeIfPossible(() -> {
                if (!menu.live()) return;
                if (error != null) { menu.source.sendFailure(FailureMessages.message(error)); return; }
                if (view.failure().isPresent()) { Command.sendOperationFailure(menu.source, view.failure()); return; }
                completed.accept(view);
            }));
    }

    private static void switchView(Menu previous, Optional<BranchRef> branch) {
        var menu = new Menu(previous.source, previous.uploadOnly);
        menus.put(Command.ticketOwner(menu.source), menu);
        menu.branch = branch;
        query(menu, view -> show(menu, view, 1));
    }

    private static void show(Menu menu, BackupView view, int requestedPage) {
        menu.view = view;
        var entries = new HashMap<BackupId, BackupView.Entry>();
        for (var entry : view.entries()) if (!menu.uploadOnly || entry.ready()) entries.put(entry.detail().backupId(), entry);
        var page = CurrentBackupListModel.create(entries.values().stream().map(BackupView.Entry::detail).toList(),
                requestedPage, ZoneId.systemDefault());
        var message = Component.empty().append(Component.translatable("minebackup.message.list_current_backups.title", page.totalEntries()));
        if (view.scope() == BackupView.Scope.BRANCH) {
            message.append("\n").append(tr("active", name(view.active())));
            if (!view.active().equals(view.viewed())) {
                message.append("  ").append(tr("viewed", name(view.viewed()))).append("  ")
                        .append(menu.button(tr("back"), menu.permission(), () -> switchView(menu, Optional.empty())));
                if (can(menu, CommandCapability.RESTORE) && CloudCommands.available(menu.binding, "branchCheckout"))
                    message.append("  ").append(menu.button(tr("checkout"), CommandCapability.RESTORE, () -> branches(menu, true)));
            }
            if (view.divergent()) message.append("  ").append(tr("divergent").withStyle(ChatFormatting.GOLD));
            if (can(menu, CommandCapability.BROWSE))
                message.append("  ").append(menu.button(tr("branches"), CommandCapability.BROWSE, () -> branches(menu, false)));
        } else if (view.scope() == BackupView.Scope.ALL_BRANCHES) message.append("\n").append(tr("all"));
        if (page.rows().isEmpty()) message.append("\n").append(tr("empty"));
        for (var row : page.rows()) {
            var entry = entries.get(row.backup().backupId());
            message.append("\n\n");
            if (!menu.uploadOnly && BackupActions.selectable(entry, CommandCapability.RESTORE) && can(menu, CommandCapability.RESTORE))
                message.append(menu.button(Component.translatable("minebackup.message.list_current_backups.restore"),
                        CommandCapability.RESTORE, () -> restore(menu, entry)).withStyle(style -> style.withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal(row.fileName()))))).append("  ");
            if (entry.ready() && can(menu, CommandCapability.CLOUD_UPLOAD) && CloudCommands.available(menu.binding, "cloudUpload"))
                message.append(menu.button(tr("upload"), CommandCapability.CLOUD_UPLOAD,
                        () -> CloudCommands.submit(menu.source, entry.reference(), menu.binding))).append("  ");
            if (entry.cloudRestorable()) message.append(tr("restore_download").withStyle(ChatFormatting.GRAY)).append("  ");
            else if (!entry.ready()) message.append(tr("nonlocal").withStyle(ChatFormatting.GRAY)).append("  ");
            message.append(Command.currentBackupLabel(row).withStyle(style -> style.withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal(row.fileName())))));
        }
        if (page.totalPages() > 1) {
            message.append("\n\n");
            if (page.hasPrevious()) message.append(menu.button(tr("prev"), menu.permission(),
                    () -> redisplay(menu, view, page.currentPage()-1))).append("  ");
            message.append(Component.translatable("minebackup.message.list_current_backups.page", page.currentPage(), page.totalPages()));
            if (page.hasNext()) message.append("  ").append(menu.button(tr("next"), menu.permission(),
                    () -> redisplay(menu, view, page.currentPage()+1)));
        }
        menu.source.sendSuccess(() -> message, false);
    }

    // Every rendered page gets a fresh ticket so earlier chat buttons can never address a different row.
    private static Menu replace(Menu old) {
        var next = new Menu(old.source, old.uploadOnly);
        menus.put(Command.ticketOwner(old.source), next);
        next.branch = old.branch;
        next.view = old.view;
        return next;
    }
    private static void redisplay(Menu old, BackupView view, int page) { show(replace(old), view, page); }

    private static void restore(Menu menu, BackupView.Entry entry) {
        if (menu.view.active().equals(menu.view.viewed())) {
            Command.executeRestoreCurrent(menu.source, entry.reference().backupId().value(), menu.binding); return;
        }
        var next = replace(menu);
        var prompt = tr("restore_warning", name(menu.view.viewed()), entry.detail().label().orElse(entry.reference().backupId().value()),
                name(menu.view.active())).append("  ").append(next.button(tr("confirm"), CommandCapability.RESTORE,
                () -> Command.executeRestoreCurrent(next.source, entry.reference().backupId().value(), next.binding)));
        next.source.sendSuccess(() -> prompt, false);
    }

    private static void branches(Menu menu, boolean checkout) {
        MineBackup.api().listCurrentBranches(BranchCatalogRequest.names(Command.callerId(menu.source))).whenComplete((catalog, error) ->
            menu.source.getServer().executeIfPossible(() -> {
                if (!menu.live()) return;
                if (error != null) { menu.source.sendFailure(FailureMessages.message(error)); return; }
                if (catalog.failure().isPresent()) { Command.sendOperationFailure(menu.source, catalog.failure()); return; }
                if (checkout) {
                    var selected = catalog.entries().stream().filter(e -> menu.branch.filter(e.branch()::equals).isPresent()).findFirst();
                    if (can(menu, CommandCapability.RESTORE) && selected.isPresent()) CheckoutCommands.preview(menu.source, selected.get());
                    else menu.source.sendFailure(tr("stale"));
                } else if (can(menu, CommandCapability.BROWSE)) branchPage(menu, catalog.entries(), 0);
            }));
    }

    private static void branchPage(Menu old, List<BranchEntry> entries, int start) {
        var menu = replace(old);
        var msg = tr("branches");
        for (var e : entries.subList(start, Math.min(start+5,entries.size()))) {
            String label = e.name();
            if (entries.stream().filter(b -> b.name().equalsIgnoreCase(e.name())).count() > 1) label += " [" + e.branch().branchId() + "]";
            msg.append("\n").append(menu.button(Component.literal(label), CommandCapability.BROWSE, () -> switchView(menu, Optional.of(e.branch()))));
        }
        if (start > 0) msg.append("  ").append(menu.button(tr("prev"), CommandCapability.BROWSE, () -> branchPage(menu, entries, start-5)));
        if (start+5 < entries.size()) msg.append("  ").append(menu.button(tr("next"), CommandCapability.BROWSE, () -> branchPage(menu, entries, start+5)));
        menu.source.sendSuccess(() -> msg, false);
    }
    private static boolean can(Menu menu, CommandCapability permission) { return Command.canSeeCurrentCatalog(menu.source, menu.binding, permission); }
    private static Component name(Optional<BackupView.Branch> branch) {
        return branch.map(b -> Component.literal(b.name())).orElseGet(() -> tr("no_branch"));
    }
    static MutableComponent tr(String key, Object... args) { return Component.translatable("minebackup.cloud." + key, args); }
}
