package com.leafuke.minebackup.command;

import com.leafuke.minebackup.compat.TextEvents;
import com.leafuke.minebackup.MineBackup;
import com.leafuke.minebackup.api.v2.*;
import com.leafuke.minebackup.interop.InteropClient;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.util.Formatting;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.server.command.CommandManager;
import net.minecraft.text.Text;
import net.minecraft.text.MutableText;
import net.minecraft.server.network.ServerPlayerEntity;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

final class CheckoutCommands {
    private static final int PAGE_SIZE = 4;
    private static final HashMap<Object, Menu> menus = new HashMap<>();

    private static final class Menu {
        final UUID id = UUID.randomUUID();
        final InteropClient.Binding binding = MineBackup.knotLink().client().binding();
        final long expires = System.nanoTime() + Duration.ofMinutes(2).toNanos();
        final CommandCapability permission;
        List<BranchEntry> entries = List.of();
        BranchSelection selection;
        UUID activeBranch;
        Text heading = Text.empty();
        int page;

        Menu(CommandCapability permission) { this.permission = permission; }
        boolean expired() { return System.nanoTime() - expires >= 0; }
    }

    static void registerCleanup() {
        ServerTickEvents.END_SERVER_TICK.register(server -> menus.entrySet().removeIf(e ->
                e.getValue().expired() || e.getValue().binding != MineBackup.knotLink().client().binding()
                || e.getKey() instanceof ServerPlayerEntity player && server.getPlayerManager().getPlayer(player.getUuid()) != player));
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> menus.clear());
    }

    static LiteralArgumentBuilder<ServerCommandSource> checkout() {
        return CommandManager.literal("checkout")
                .requires(s -> allowed(s, CommandCapability.BROWSE) || allowed(s, CommandCapability.RESTORE))
                .executes(c -> list(c.getSource(), null))
                .then(CommandManager.argument("branch", StringArgumentType.greedyString())
                        .requires(s -> allowed(s, CommandCapability.RESTORE))
                        .suggests((c,b) -> suggest(c.getSource(), b))
                        .executes(c -> list(c.getSource(), StringArgumentType.getString(c,"branch").strip())));
    }

    static LiteralArgumentBuilder<ServerCommandSource> action() {
        return CommandManager.literal("checkout-action")
                .requires(s -> allowed(s, CommandCapability.BROWSE) || allowed(s, CommandCapability.RESTORE))
                .then(CommandManager.argument("token", StringArgumentType.word())
                        .then(CommandManager.argument("action", StringArgumentType.word())
                                .executes(c -> act(c.getSource(), StringArgumentType.getString(c,"token"),
                                        StringArgumentType.getString(c,"action")))));
    }

    private static boolean allowed(ServerCommandSource source, CommandCapability capability) {
        return CommandPermissions.canUse(source, capability);
    }

    private static CompletableFuture<Suggestions> suggest(ServerCommandSource source, SuggestionsBuilder builder) {
        var binding = MineBackup.knotLink().client().binding();
        if (binding == null) return builder.buildFuture();
        return BranchSuggestions.catalog(binding, Command.callerId(source)).thenCompose(catalog ->
                source.getServer().submit(() -> {
                    if (Command.canSeeCurrentCatalog(source, binding, CommandCapability.RESTORE)) {
                        String prefix = builder.getRemainingLowerCase();
                        catalog.entries().stream().filter(e -> e.tip().isPresent()).map(BranchEntry::name)
                                .filter(n -> n.length() <= 256 && n.toLowerCase(Locale.ROOT).startsWith(prefix))
                                .distinct().limit(40).forEach(builder::suggest);
                    }
                    return builder.build();
                })).exceptionally(error -> builder.build());
    }

    private static Menu open(ServerCommandSource source, CommandCapability capability) {
        Menu menu = new Menu(capability);
        menus.put(Command.ticketOwner(source), menu);
        return menu;
    }

    private static boolean live(ServerCommandSource source, Menu menu) {
        return menus.get(Command.ticketOwner(source)) == menu && !menu.expired()
                && Command.canSeeCurrentCatalog(source, menu.binding, menu.permission);
    }

    private static int list(ServerCommandSource source, String name) {
        CommandCapability permission = name == null ? CommandCapability.BROWSE : CommandCapability.RESTORE;
        if (!allowed(source, permission)) { source.sendError(tr("permission")); return 0; }
        var menu = open(source, permission);
        MineBackup.api().listCurrentBranches(BranchCatalogRequest.list(Command.callerId(source)))
                .whenComplete((result, error) -> source.getServer().execute(() -> {
                    if (!live(source, menu) || !success(source, result, error)) return;
                    menu.activeBranch = result.activeBranchId().orElse(null);
                    menu.entries = result.entries().stream().filter(e -> name == null || e.name().equalsIgnoreCase(name)).toList();
                    if (menu.entries.isEmpty() && name != null) { source.sendError(tr("missing", name)); return; }
                    if (name != null && menu.entries.size() == 1) { preview(source, menu.entries.getFirst()); return; }
                    var heading = Text.empty()
                            .append(tr("list_heading", active(result)).formatted(Formatting.WHITE, Formatting.BOLD))
                            .append("\n").append(projectSource(result));
                    if (name != null) heading.append("\n").append(tr("ambiguous").formatted(Formatting.GOLD));
                    menu.heading = heading;
                    page(source, menu);
                }));
        return 1;
    }

    private static boolean success(ServerCommandSource source, BranchCatalogResult result, Throwable error) {
        if (error != null) { source.sendError(FailureMessages.message(error)); return false; }
        if (result.failure().isEmpty()) return true;
        var failure = result.failure().get();
        source.sendError(switch (failure.code()) {
            case UNSUPPORTED -> tr("unsupported");
            case TARGET_SELECTION_REQUIRED -> tr("select_project");
            default -> FailureMessages.detail(failure);
        });
        return false;
    }

    private static Text active(BranchCatalogResult result) {
        return result.activeName().isBlank() ? tr("detached") : Text.literal(result.activeName());
    }

    private static Text projectSource(BranchCatalogResult result) {
        return tr("project_source", result.project(), result.source()).formatted(Formatting.GRAY);
    }

    private static void page(ServerCommandSource source, Menu menu) {
        var message = Text.empty().append(menu.heading);
        if (menu.entries.isEmpty()) {
            send(source, message.append("\n").append(tr("empty").formatted(Formatting.GRAY)));
            return;
        }

        int first = menu.page * PAGE_SIZE;
        int end = Math.min(first + PAGE_SIZE, menu.entries.size());
        for (int i = first; i < end; i++) {
            var entry = menu.entries.get(i);
            boolean sameName = menu.entries.stream().anyMatch(other -> other != entry && other.name().equalsIgnoreCase(entry.name()));
            var name = Text.literal(entry.name());
            if (sameName) name.append(" [" + entry.branch().branchId() + "]");
            message.append(i == first ? "\n" : "\n\n");
            if (entry.tip().isPresent() && allowed(source, CommandCapability.RESTORE)) {
                message.append(button(source, menu, Integer.toString(i + 1), name, Formatting.AQUA));
            } else {
                message.append(name.formatted(Formatting.WHITE));
            }
            message.append(Text.literal("  ·  ").formatted(Formatting.GRAY))
                    .append(state(entry).formatted(Formatting.GRAY));
            if (entry.branch().branchId().equals(menu.activeBranch) && entry.state() != BranchEntry.State.ALREADY_CURRENT) {
                message.append("  ").append(tr("active_behind").formatted(Formatting.GOLD));
            }
        }

        if (menu.entries.size() > PAGE_SIZE) {
            message.append("\n\n");
            if (menu.page > 0) message.append(button(source, menu, "prev", tr("previous"), Formatting.AQUA)).append("    ");
            int pages = Math.ceilDiv(menu.entries.size(), PAGE_SIZE);
            message.append(Text.translatableWithFallback("minebackup.message.list_current_backups.page", "Page %s/%s",
                    menu.page + 1, pages).formatted(Formatting.GRAY));
            if (end < menu.entries.size()) message.append("    ").append(button(source, menu, "next", tr("next"), Formatting.AQUA));
        }
        send(source, message);
    }

    private static MutableText state(BranchEntry entry) {
        return tr("state." + entry.state().name().toLowerCase(Locale.ROOT));
    }

    static void preview(ServerCommandSource source, BranchEntry entry) {
        if (entry.tip().isEmpty()) { source.sendError(state(entry)); return; }
        var menu = open(source, CommandCapability.RESTORE);
        MineBackup.api().listCurrentBranches(BranchCatalogRequest.preview(Command.callerId(source), entry.tip().get()))
                .whenComplete((result, error) -> source.getServer().execute(() -> {
                    if (!live(source, menu) || !success(source, result, error)) return;
                    var target = result.entries().getFirst();
                    if (target.state() == BranchEntry.State.ALREADY_CURRENT) { send(source, tr("already")); return; }
                    if (target.selection().isEmpty()) { source.sendError(state(target)); return; }
                    menu.selection = target.selection().get();
                    var message = Text.empty()
                            .append(tr("preview_heading", active(result), target.name()).formatted(Formatting.WHITE, Formatting.BOLD))
                            .append("\n").append(projectSource(result))
                            .append("\n").append(tr("version", target.versionId().orElseThrow().toString()).formatted(Formatting.GRAY))
                            .append("\n\n").append(tr("safety").formatted(Formatting.WHITE));
                    if (target.state() == BranchEntry.State.PREPARE_REQUIRED) {
                        message.append("\n").append(tr("prepare").formatted(Formatting.GRAY));
                    }
                    String notice = source.getServer().isDedicated() ? "restart_notice" : "rejoin_notice";
                    message.append("\n").append(tr(notice).formatted(Formatting.GOLD))
                            .append("\n\n").append(button(source, menu, "confirm", tr("confirm"), Formatting.GOLD))
                            .append(source.getPlayer() == null ? "\n" : "     ")
                            .append(button(source, menu, "cancel", Text.translatable("gui.cancel"), Formatting.AQUA));
                    send(source, message);
                }));
    }

    private static int act(ServerCommandSource source, String token, String action) {
        Object owner = Command.ticketOwner(source);
        Menu menu = menus.get(owner);
        if (menu == null || !menu.id.toString().equals(token) || !live(source, menu)) {
            source.sendError(tr("expired")); return 0;
        }
        if (action.equals("cancel")) { menus.remove(owner); send(source, tr("cancelled")); return 1; }
        if (action.equals("next") || action.equals("prev")) {
            int next = menu.page + (action.equals("next") ? 1 : -1);
            if (next < 0 || next * PAGE_SIZE >= menu.entries.size()) return 0;
            menu.page = next;
            page(source, menu);
            return 1;
        }
        if (!Command.canSeeCurrentCatalog(source, menu.binding, CommandCapability.RESTORE)) return 0;
        if (action.equals("confirm") && menu.selection != null) {
            menus.remove(owner);
            var handle = MineBackup.api().checkoutCurrentBranch(BranchCheckoutRequest.create(Command.callerId(source), menu.selection));
            if (!handle.phase().isTerminal()) send(source,tr("submitted", handle.id().toString()));
            handle.completion().whenComplete((result, error) -> source.getServer().execute(() -> {
                // Successful world changes and rejoin are announced by the operation's world audience.
                if (!Command.canSeeCurrentCatalog(source, menu.binding, CommandCapability.RESTORE)) return;
                if (error != null) source.sendError(FailureMessages.message(error));
                else if (result.failure().isPresent() && !MineBackup.presented(handle.id()))
                    source.sendError(FailureMessages.detail(result.failure().get(), handle.id().toString()));
            }));
            return 1;
        }
        try {
            int index = Integer.parseInt(action) - 1;
            if (index < 0 || index >= menu.entries.size()) return 0;
            preview(source, menu.entries.get(index));
            return 1;
        } catch (NumberFormatException invalid) { return 0; }
    }

    private static MutableText button(ServerCommandSource source, Menu menu, String action, Text label, Formatting color) {
        String command = "/mb checkout-action " + menu.id + " " + action;
        var button = Text.literal("[").append(label).append("]").formatted(color);
        if (source.getPlayer() == null) return button.append(Text.literal("  " + command).formatted(Formatting.GRAY));
        return button.styled(style -> style.withClickEvent(TextEvents.runCommand(command)));
    }

    private static void send(ServerCommandSource source, Text text) { source.sendFeedback(() -> text, false); }
    private static MutableText tr(String key, Object... args) { return Text.translatable("minebackup.checkout." + key, args); }

    /** Only tab completion reuses this short-lived read. Preview and confirmation always revalidate. */
    private static final class BranchSuggestions {
        private static InteropClient.Binding origin;
        private static CompletableFuture<BranchCatalogResult> cached;
        private static long started;
        static synchronized CompletableFuture<BranchCatalogResult> catalog(InteropClient.Binding binding, String caller) {
            long now = System.nanoTime();
            if (origin != binding || cached == null || cached.isDone() && now - started > Duration.ofSeconds(3).toNanos()) {
                origin = binding;
                started = now;
                cached = MineBackup.api().listCurrentBranches(BranchCatalogRequest.list(caller)).toCompletableFuture();
            }
            return cached;
        }
    }
}
