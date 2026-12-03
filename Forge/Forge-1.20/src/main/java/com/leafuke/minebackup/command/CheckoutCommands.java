package com.leafuke.minebackup.command;

import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import com.leafuke.minebackup.MineBackup;
import com.leafuke.minebackup.api.v2.*;
import com.leafuke.minebackup.interop.InteropClient;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerPlayer;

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
        Component heading = Component.empty();
        int page;

        Menu(CommandCapability permission) { this.permission = permission; }
        boolean expired() { return System.nanoTime() - expires >= 0; }
    }

    static void registerCleanup() {
        MinecraftForge.EVENT_BUS.addListener((TickEvent.ServerTickEvent event) -> {
            if (event.phase != TickEvent.Phase.END) return;
            var server = event.getServer();
            menus.entrySet().removeIf(e ->
                e.getValue().expired() || e.getValue().binding != MineBackup.knotLink().client().binding()
                || e.getKey() instanceof ServerPlayer player && server.getPlayerList().getPlayer(player.getUUID()) != player);
        });
        MinecraftForge.EVENT_BUS.addListener((ServerStoppingEvent event) -> menus.clear());
    }

    static LiteralArgumentBuilder<CommandSourceStack> checkout() {
        return Commands.literal("checkout")
                .requires(s -> allowed(s, CommandCapability.BROWSE) || allowed(s, CommandCapability.RESTORE))
                .executes(c -> list(c.getSource(), null))
                .then(Commands.argument("branch", StringArgumentType.greedyString())
                        .requires(s -> allowed(s, CommandCapability.RESTORE))
                        .suggests((c,b) -> suggest(c.getSource(), b))
                        .executes(c -> list(c.getSource(), StringArgumentType.getString(c,"branch").strip())));
    }

    static LiteralArgumentBuilder<CommandSourceStack> action() {
        return Commands.literal("checkout-action")
                .requires(s -> allowed(s, CommandCapability.BROWSE) || allowed(s, CommandCapability.RESTORE))
                .then(Commands.argument("token", StringArgumentType.word())
                        .then(Commands.argument("action", StringArgumentType.word())
                                .executes(c -> act(c.getSource(), StringArgumentType.getString(c,"token"),
                                        StringArgumentType.getString(c,"action")))));
    }

    private static boolean allowed(CommandSourceStack source, CommandCapability capability) {
        return CommandPermissions.canUse(source, capability);
    }

    private static CompletableFuture<Suggestions> suggest(CommandSourceStack source, SuggestionsBuilder builder) {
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

    private static Menu open(CommandSourceStack source, CommandCapability capability) {
        Menu menu = new Menu(capability);
        menus.put(Command.ticketOwner(source), menu);
        return menu;
    }

    private static boolean live(CommandSourceStack source, Menu menu) {
        return menus.get(Command.ticketOwner(source)) == menu && !menu.expired()
                && Command.canSeeCurrentCatalog(source, menu.binding, menu.permission);
    }

    private static int list(CommandSourceStack source, String name) {
        CommandCapability permission = name == null ? CommandCapability.BROWSE : CommandCapability.RESTORE;
        if (!allowed(source, permission)) { source.sendFailure(tr("permission")); return 0; }
        var menu = open(source, permission);
        MineBackup.api().listCurrentBranches(BranchCatalogRequest.list(Command.callerId(source)))
                .whenComplete((result, error) -> source.getServer().executeIfPossible(() -> {
                    if (!live(source, menu) || !success(source, result, error)) return;
                    menu.activeBranch = result.activeBranchId().orElse(null);
                    menu.entries = result.entries().stream().filter(e -> name == null || e.name().equalsIgnoreCase(name)).toList();
                    if (menu.entries.isEmpty() && name != null) { source.sendFailure(tr("missing", name)); return; }
                    if (name != null && menu.entries.size() == 1) { preview(source, menu.entries.get(0)); return; }
                    var heading = Component.empty()
                            .append(tr("list_heading", active(result)).withStyle(ChatFormatting.WHITE, ChatFormatting.BOLD))
                            .append("\n").append(projectSource(result));
                    if (name != null) heading.append("\n").append(tr("ambiguous").withStyle(ChatFormatting.GOLD));
                    menu.heading = heading;
                    page(source, menu);
                }));
        return 1;
    }

    private static boolean success(CommandSourceStack source, BranchCatalogResult result, Throwable error) {
        if (error != null) { source.sendFailure(FailureMessages.message(error)); return false; }
        if (result.failure().isEmpty()) return true;
        var failure = result.failure().get();
        source.sendFailure(switch (failure.code()) {
            case UNSUPPORTED -> tr("unsupported");
            case TARGET_SELECTION_REQUIRED -> tr("select_project");
            default -> FailureMessages.detail(failure);
        });
        return false;
    }

    private static Component active(BranchCatalogResult result) {
        return result.activeName().isBlank() ? tr("detached") : Component.literal(result.activeName());
    }

    private static Component projectSource(BranchCatalogResult result) {
        return tr("project_source", result.project(), result.source()).withStyle(ChatFormatting.GRAY);
    }

    private static void page(CommandSourceStack source, Menu menu) {
        var message = Component.empty().append(menu.heading);
        if (menu.entries.isEmpty()) {
            send(source, message.append("\n").append(tr("empty").withStyle(ChatFormatting.GRAY)));
            return;
        }

        int first = menu.page * PAGE_SIZE;
        int end = Math.min(first + PAGE_SIZE, menu.entries.size());
        for (int i = first; i < end; i++) {
            var entry = menu.entries.get(i);
            boolean sameName = menu.entries.stream().anyMatch(other -> other != entry && other.name().equalsIgnoreCase(entry.name()));
            var name = Component.literal(entry.name());
            if (sameName) name.append(" [" + entry.branch().branchId() + "]");
            message.append(i == first ? "\n" : "\n\n");
            if (entry.tip().isPresent() && allowed(source, CommandCapability.RESTORE)) {
                message.append(button(source, menu, Integer.toString(i + 1), name, ChatFormatting.AQUA));
            } else {
                message.append(name.withStyle(ChatFormatting.WHITE));
            }
            message.append(Component.literal("  ·  ").withStyle(ChatFormatting.GRAY))
                    .append(state(entry).withStyle(ChatFormatting.GRAY));
            if (entry.branch().branchId().equals(menu.activeBranch) && entry.state() != BranchEntry.State.ALREADY_CURRENT) {
                message.append("  ").append(tr("active_behind").withStyle(ChatFormatting.GOLD));
            }
        }

        if (menu.entries.size() > PAGE_SIZE) {
            message.append("\n\n");
            if (menu.page > 0) message.append(button(source, menu, "prev", tr("previous"), ChatFormatting.AQUA)).append("    ");
            int pages = (menu.entries.size() + PAGE_SIZE - 1) / PAGE_SIZE;
            message.append(Component.translatableWithFallback("minebackup.message.list_current_backups.page", "Page %s/%s",
                    menu.page + 1, pages).withStyle(ChatFormatting.GRAY));
            if (end < menu.entries.size()) message.append("    ").append(button(source, menu, "next", tr("next"), ChatFormatting.AQUA));
        }
        send(source, message);
    }

    private static MutableComponent state(BranchEntry entry) {
        return tr("state." + entry.state().name().toLowerCase(Locale.ROOT));
    }

    static void preview(CommandSourceStack source, BranchEntry entry) {
        if (entry.tip().isEmpty()) { source.sendFailure(state(entry)); return; }
        var menu = open(source, CommandCapability.RESTORE);
        MineBackup.api().listCurrentBranches(BranchCatalogRequest.preview(Command.callerId(source), entry.tip().get()))
                .whenComplete((result, error) -> source.getServer().executeIfPossible(() -> {
                    if (!live(source, menu) || !success(source, result, error)) return;
                    var target = result.entries().get(0);
                    if (target.state() == BranchEntry.State.ALREADY_CURRENT) { send(source, tr("already")); return; }
                    if (target.selection().isEmpty()) { source.sendFailure(state(target)); return; }
                    menu.selection = target.selection().get();
                    var message = Component.empty()
                            .append(tr("preview_heading", active(result), target.name()).withStyle(ChatFormatting.WHITE, ChatFormatting.BOLD))
                            .append("\n").append(projectSource(result))
                            .append("\n").append(tr("version", target.versionId().orElseThrow().toString()).withStyle(ChatFormatting.GRAY))
                            .append("\n\n").append(tr("safety").withStyle(ChatFormatting.WHITE));
                    if (target.state() == BranchEntry.State.PREPARE_REQUIRED) {
                        message.append("\n").append(tr("prepare").withStyle(ChatFormatting.GRAY));
                    }
                    String notice = source.getServer().isDedicatedServer() ? "restart_notice" : "rejoin_notice";
                    message.append("\n").append(tr(notice).withStyle(ChatFormatting.GOLD))
                            .append("\n\n").append(button(source, menu, "confirm", tr("confirm"), ChatFormatting.GOLD))
                            .append(source.getPlayer() == null ? "\n" : "     ")
                            .append(button(source, menu, "cancel", Component.translatable("gui.cancel"), ChatFormatting.AQUA));
                    send(source, message);
                }));
    }

    private static int act(CommandSourceStack source, String token, String action) {
        Object owner = Command.ticketOwner(source);
        Menu menu = menus.get(owner);
        if (menu == null || !menu.id.toString().equals(token) || !live(source, menu)) {
            source.sendFailure(tr("expired")); return 0;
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
            handle.completion().whenComplete((result, error) -> source.getServer().executeIfPossible(() -> {
                // Successful world changes and rejoin are announced by the operation's world audience.
                if (!Command.canSeeCurrentCatalog(source, menu.binding, CommandCapability.RESTORE)) return;
                if (error != null) source.sendFailure(FailureMessages.message(error));
                else if (result.failure().isPresent() && !MineBackup.presented(handle.id()))
                    source.sendFailure(FailureMessages.detail(result.failure().get(), handle.id().toString()));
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

    private static MutableComponent button(CommandSourceStack source, Menu menu, String action, Component label, ChatFormatting color) {
        String command = "/mb checkout-action " + menu.id + " " + action;
        var button = Component.literal("[").append(label).append("]").withStyle(color);
        if (source.getPlayer() == null) return button.append(Component.literal("  " + command).withStyle(ChatFormatting.GRAY));
        return button.withStyle(style -> style.withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, command)));
    }

    private static void send(CommandSourceStack source, Component text) { source.sendSuccess(() -> text, false); }
    private static MutableComponent tr(String key, Object... args) { return Component.translatable("minebackup.checkout." + key, args); }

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
