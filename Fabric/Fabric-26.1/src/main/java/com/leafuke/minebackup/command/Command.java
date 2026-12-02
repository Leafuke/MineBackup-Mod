package com.leafuke.minebackup.command;

import com.leafuke.minebackup.MineBackup;
import com.leafuke.minebackup.api.v2.BackupCatalogRequest;
import com.leafuke.minebackup.api.v2.BackupCatalogResult;
import com.leafuke.minebackup.api.v2.BackupDetail;
import com.leafuke.minebackup.api.v2.BackupRequest;
import com.leafuke.minebackup.api.v2.BackupResult;
import com.leafuke.minebackup.api.v2.CurrentWorldAutomationMode;
import com.leafuke.minebackup.api.v2.CurrentWorldAutomationState;
import com.leafuke.minebackup.api.v2.OperationFailure;
import com.leafuke.minebackup.api.v2.OperationHandle;
import com.leafuke.minebackup.api.v2.OperationPhase;
import com.leafuke.minebackup.api.v2.RestoreRequest;
import com.leafuke.minebackup.api.v2.RestoreResult;
import com.leafuke.minebackup.config.Config;
import com.leafuke.minebackup.interop.InteropClient;
import com.leafuke.minebackup.interop.InteropClient.Selection;
import com.leafuke.minebackup.knotlink.protocol.KnotLinkRequest;
import com.leafuke.minebackup.knotlink.protocol.KnotLinkResponse;
import com.leafuke.minebackup.runtime.AutomationUpdateResult;
import com.leafuke.minebackup.runtime.LocalSaveCoordinator;
import com.leafuke.minebackup.runtime.RestoreControlResult;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;

import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.storage.LevelResource;

import java.nio.file.Files;
import java.time.Duration;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

public final class Command {
    private static final DateTimeFormatter AUTOMATION_TIME_FORMAT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.systemDefault());

    private Command() {
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("mb")
                .requires(CommandPermissions::hasAnyAccess)
                .executes(context -> sendHelp(context.getSource()))
                .then(statusCommand())
                .then(CheckoutCommands.checkout())
                .then(CheckoutCommands.action())
                .then(Commands.literal("choose")
                        .requires(Command::canChooseBackup)
                        .then(Commands.argument("ticket", StringArgumentType.word())
                                .then(Commands.argument("option", IntegerArgumentType.integer(0))
                                        .executes(c -> chooseBackup(c.getSource(), StringArgumentType.getString(c, "ticket"),
                                                IntegerArgumentType.getInteger(c, "option"))))))
                .then(Commands.literal("help")
                        .executes(context -> sendHelp(context.getSource()))
                        .then(Commands.argument("command", StringArgumentType.greedyString())
                                .suggests((context, builder) -> CommandHelpRegistry.suggestCommands(
                                        context.getSource(), builder))
                                .executes(context -> {
                                    String command = StringArgumentType.getString(context, "command");
                                    context.getSource().sendSuccess(
                                            () -> CommandHelpRegistry.buildCommandHelp(
                                                    context.getSource(), command),
                                            false);
                                    return 1;
                                })))
                .then(Commands.literal("save")
                        .requires(source -> CommandPermissions.canUse(
                                source, CommandCapability.BACKUP))
                        .executes(context -> saveCurrentWorld(context.getSource()) ? 1 : 0))
                .then(Commands.literal("backup")
                        .requires(source -> CommandPermissions.canUse(
                                source, CommandCapability.BACKUP))
                        .executes(context -> executeBackupCurrent(context.getSource(), null))
                        .then(Commands.argument("comment", StringArgumentType.greedyString())
                                .executes(context -> executeBackupCurrent(
                                        context.getSource(),
                                        StringArgumentType.getString(context, "comment")))))
                .then(Commands.literal("restore")
                        .requires(source -> CommandPermissions.canUse(
                                source, CommandCapability.RESTORE))
                        .executes(context -> executeRestoreCurrent(context.getSource(), null))
                        .then(Commands.argument("file", StringArgumentType.string())
                                .suggests((context, builder) ->
                                        CommandSuggestions.suggestCurrentBackups(context.getSource(), builder))
                                .executes(context -> executeRestoreCurrent(
                                        context.getSource(),
                                        StringArgumentType.getString(context, "file")))))
                .then(Commands.literal("confirm")
                        .requires(source -> CommandPermissions.canUse(
                                source, CommandCapability.RESTORE))
                        .executes(context -> executeRestoreConfirm(context.getSource())))
                .then(Commands.literal("stop")
                        .requires(source -> CommandPermissions.canUse(
                                source, CommandCapability.RESTORE))
                        .executes(context -> executeRestoreStop(context.getSource())))
                .then(buildTargetCommands())
                .then(buildListCommands())
                .then(buildAutoCommands()));
    }

    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> statusCommand() {
        return Commands.literal("status")
                .requires(source -> CommandPermissions.canUse(source, CommandCapability.BROWSE))
                .executes(context -> linkStatus(context.getSource(), Selection.REFRESH, ""))
                .then(selectionCommand("select", Selection.SESSION))
                .then(selectionCommand("fix", Selection.FIX))
                .then(Commands.literal("ask").requires(Command::canManageProjects)
                        .executes(context -> linkStatus(context.getSource(), Selection.ASK, "")));
    }

    public static boolean canManageProjects(CommandSourceStack source) {
        return CommandPermissions.canUse(source, CommandCapability.BROWSE)
                && CommandPermissions.canUse(source, CommandCapability.TARGET_RESTORE);
    }

    private static boolean canChooseBackup(CommandSourceStack source) {
        return canManageProjects(source) && CommandPermissions.canUse(source, CommandCapability.BACKUP);
    }

    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> selectionCommand(
            String name, Selection action) {
        return Commands.literal(name).requires(Command::canManageProjects)
                .then(Commands.argument("choice", StringArgumentType.greedyString()).suggests((context, builder) -> {
                    MineBackup.knotLink().client().status().choices().forEach(c -> builder.suggest(c.key()));
                    return builder.buildFuture();
                }).executes(c -> linkStatus(c.getSource(), action, StringArgumentType.getString(c, "choice"))));
    }

    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> buildTargetCommands() {
        return Commands.literal("target")
                .then(Commands.literal("backup")
                        .requires(source -> CommandPermissions.canUse(
                                source, CommandCapability.TARGET_BACKUP))
                        .then(Commands.argument("config_id", StringArgumentType.word())
                                .suggests((context, builder) -> CommandSuggestions.suggestConfigIds(builder))
                                .then(Commands.argument("folder", StringArgumentType.string())
                                        .suggests((context, builder) -> CommandSuggestions.suggestFolders(
                                                StringArgumentType.getString(context, "config_id"),
                                                builder))
                                        .executes(context -> executeBackupTarget(
                                                context.getSource(),
                                                StringArgumentType.getString(context, "config_id"),
                                                StringArgumentType.getString(context, "folder"),
                                                null))
                                        .then(Commands.argument("comment", StringArgumentType.greedyString())
                                                .executes(context -> executeBackupTarget(
                                                        context.getSource(),
                                                        StringArgumentType.getString(context, "config_id"),
                                                        StringArgumentType.getString(context, "folder"),
                                                        StringArgumentType.getString(context, "comment")))))))
                .then(Commands.literal("restore")
                        .requires(source -> CommandPermissions.canUse(
                                source, CommandCapability.TARGET_RESTORE))
                        .then(Commands.argument("config_id", StringArgumentType.word())
                                .suggests((context, builder) -> CommandSuggestions.suggestConfigIds(builder))
                                .then(Commands.argument("folder", StringArgumentType.string())
                                        .suggests((context, builder) -> CommandSuggestions.suggestFolders(
                                                StringArgumentType.getString(context, "config_id"),
                                                builder))
                                        .then(Commands.argument("file", StringArgumentType.string())
                                                .suggests((context, builder) -> CommandSuggestions.suggestBackups(
                                                        StringArgumentType.getString(context, "config_id"),
                                                        StringArgumentType.getString(context, "folder"),
                                                        builder))
                                                .executes(context -> executeRestoreTarget(
                                                        context.getSource(),
                                                        StringArgumentType.getString(context, "config_id"),
                                                        StringArgumentType.getString(context, "folder"),
                                                        StringArgumentType.getString(context, "file")))))));
    }

    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> buildListCommands() {
        return Commands.literal("list")
                .requires(source -> CommandPermissions.canUse(
                        source, CommandCapability.BROWSE))
                .then(Commands.literal("configs")
                        .executes(context -> executeListConfigs(context.getSource())))
                .then(Commands.literal("folders")
                        .then(Commands.argument("config_id", StringArgumentType.word())
                                .suggests((context, builder) -> CommandSuggestions.suggestConfigIds(builder))
                                .executes(context -> executeListFolders(
                                        context.getSource(),
                                        StringArgumentType.getString(context, "config_id")))))
                .then(Commands.literal("backups")
                        .executes(context -> executeListCurrentBackups(context.getSource(), 1))
                        .then(Commands.literal("current")
                                .executes(context -> executeListCurrentBackups(context.getSource(), 1))
                                .then(Commands.argument("page", IntegerArgumentType.integer(1))
                                        .executes(context -> executeListCurrentBackups(
                                                context.getSource(),
                                                IntegerArgumentType.getInteger(context, "page")))))
                        .then(Commands.argument("config_id", StringArgumentType.word())
                                .suggests((context, builder) -> CommandSuggestions.suggestConfigIds(builder))
                                .then(Commands.argument("folder", StringArgumentType.string())
                                        .suggests((context, builder) -> CommandSuggestions.suggestFolders(
                                                StringArgumentType.getString(context, "config_id"),
                                                builder))
                                        .executes(context -> executeListBackups(
                                                context.getSource(),
                                                StringArgumentType.getString(context, "config_id"),
                                                StringArgumentType.getString(context, "folder"))))));
    }

    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> buildAutoCommands() {
        return Commands.literal("auto")
                .requires(source -> CommandPermissions.canUse(
                        source, CommandCapability.AUTOMATION))
                .then(Commands.literal("start")
                        .then(Commands.argument(
                                        "minutes",
                                        IntegerArgumentType.integer(
                                                1,
                                                Config.MAX_AUTO_BACKUP_INTERVAL_MINUTES))
                                .executes(context -> executeAutoStart(
                                        context.getSource(),
                                        IntegerArgumentType.getInteger(context, "minutes"),
                                        CurrentWorldAutomationMode.BACKUP))
                                .then(Commands.literal("backup")
                                        .executes(context -> executeAutoStart(
                                                context.getSource(),
                                                IntegerArgumentType.getInteger(context, "minutes"),
                                                CurrentWorldAutomationMode.BACKUP)))
                                .then(Commands.literal("remind")
                                        .executes(context -> executeAutoStart(
                                                context.getSource(),
                                                IntegerArgumentType.getInteger(context, "minutes"),
                                                CurrentWorldAutomationMode.REMIND)))))
                .then(Commands.literal("stop")
                        .executes(context -> executeAutoStop(context.getSource())))
                .then(Commands.literal("status")
                        .executes(context -> executeAutoStatus(context.getSource())));
    }

    private static int executeBackupCurrent(CommandSourceStack source, String comment) {
        var link = MineBackup.knotLink().client();
        var origin = link.world();
        if (origin == null) return startBackup(source, comment, null);
        tickets.discard(ticketOwner(source));
        link.refresh().whenComplete((status, error) -> source.getServer().executeIfPossible(() -> {
            if (!live(source, origin, false)) return;
            if (error != null) { source.sendFailure(FailureMessages.message(error)); return; }
            if ("target_selection_required".equals(status.code())) {
                if (!canChooseBackup(currentSource(source))) {
                    source.sendFailure(Component.translatable("minebackup.project.ask_admin"));
                    return;
                }
                var choices = status.choices().stream().filter(c -> !c.target().isEmpty()).toList();
                var ticket = tickets.offer(ticketOwner(source), origin, comment, choices, System.nanoTime());
                source.sendSuccess(() -> Component.translatable("minebackup.project.prompt", choices.size()), false);
                for (int i = 0; i < choices.size(); i++)
                    choiceButton(source, ticket.id(), i + 1, projectName(choices.get(i)));
                choiceButton(source, ticket.id(), 0, Component.translatable("gui.cancel"));
            } else if ("connected".equals(status.code())) {
                var expected = link.binding();
                if (expected != null && expected.world() == origin) startBackup(source, comment, expected);
                else source.sendFailure(FailureMessages.status("stale_binding", ""));
            } else source.sendFailure(FailureMessages.status(status.code(), status.detail()));
        }));
        return 1;
    }

    private static final PendingProjectBackups tickets = new PendingProjectBackups();

    static Object ticketOwner(CommandSourceStack source) {
        if (source.getEntity() != null) return source.getEntity();
        return List.of(source.getServer(), source.getTextName(), source.getLevel().dimension(), source.getPosition());
    }

    public static void registerTicketCleanup() {
        CheckoutCommands.registerCleanup();
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents.END_SERVER_TICK.register(server ->
                tickets.prune(MineBackup.knotLink().client().world(), owner -> owner instanceof ServerPlayer player
                        && server.getPlayerList().getPlayer(player.getUUID()) != player, System.nanoTime()));
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.SERVER_STOPPING.register(server -> tickets.clear());
    }

    private static CommandSourceStack currentSource(CommandSourceStack source) {
        return source.getPlayer() == null ? source : source.getPlayer().createCommandSourceStack();
    }

    static boolean canSeeCurrentCatalog(
            CommandSourceStack source, InteropClient.Binding binding, CommandCapability capability) {
        var player = source.getPlayer();
        return MineBackup.knotLink().client().binding() == binding
                && (player == null || source.getServer().getPlayerList().getPlayer(player.getUUID()) == player)
                && CommandPermissions.canUse(currentSource(source), capability);
    }

    private static boolean live(CommandSourceStack source, InteropClient.World origin, boolean manage) {
        var player = source.getPlayer();
        return MineBackup.knotLink().client().isCurrentWorld(origin)
                && (player == null || source.getServer().getPlayerList().getPlayer(player.getUUID()) == player)
                && CommandPermissions.canUse(currentSource(source), CommandCapability.BACKUP)
                && (!manage || canManageProjects(currentSource(source)));
    }

    static java.util.concurrent.Callable<Boolean> projectAccess(CommandSourceStack source, InteropClient.World world,
            boolean backup, long deadline) {
        return () -> source.getServer().submit(() -> {
            var player = source.getPlayer();
            return MineBackup.knotLink().client().isCurrentWorld(world)
                    && (player == null || source.getServer().getPlayerList().getPlayer(player.getUUID()) == player)
                    && canManageProjects(currentSource(source))
                    && (!backup || System.nanoTime() - deadline < 0
                            && CommandPermissions.canUse(currentSource(source), CommandCapability.BACKUP));
        }).get(5, java.util.concurrent.TimeUnit.SECONDS);
    }

    private static Component projectName(InteropClient.Choice choice) {
        return Component.literal(choice.display() + " · ").append(Component.translatable("minebackup.project.scope." + choice.scope()));
    }

    private static void choiceButton(CommandSourceStack source, String ticket, int index, Component label) {
        String command = "/mb choose " + ticket + " " + index;
        source.sendSuccess(() -> source.getPlayer() == null ? label.copy().append("  " + command)
                : label.copy().withStyle(s -> s.withClickEvent(new ClickEvent.RunCommand(command)).withUnderlined(true)), false);
    }

    private static int chooseBackup(CommandSourceStack source, String id, int option) {
        var link = MineBackup.knotLink().client();
        var ticket = tickets.take(ticketOwner(source), id, link.world(), option, System.nanoTime());
        if (ticket == null || !live(source, ticket.world(), true)) {
            source.sendFailure(Component.translatable("minebackup.project.expired"));
            return 0;
        }
        if (option == 0) {
            source.sendSuccess(() -> Component.translatable("minebackup.project.cancelled"), false);
            return 1;
        }
        var chosen = ticket.choices().get(option - 1);
        link.choose(ticket.world(), Selection.SESSION, chosen.key(), chosen.scope(), projectAccess(source, ticket.world(), true, ticket.deadline())).whenComplete((result, error) ->
                source.getServer().executeIfPossible(() -> {
                    if (!live(source, ticket.world(), true)) return;
                    if (error != null) { source.sendFailure(FailureMessages.message(error)); return; }
                    var bound = link.binding();
                    if ("connected".equals(result.code()) && bound != null && bound.choice().key().equals(chosen.key())
                            && !ticket.expired(System.nanoTime())) startBackup(source, ticket.comment(), bound);
                    else source.sendFailure(FailureMessages.status(result.code().equals("connected") ? "stale_binding" : result.code(), result.detail()));
                }));
        return 1;
    }

    private static int startBackup(CommandSourceStack source, String comment, InteropClient.Binding expected) {
        OperationHandle<BackupResult> handle = MineBackup.backupSelected(BackupRequest.create(callerId(source), comment), expected);
        observeBackup(source, handle);
        return handle.phase() == OperationPhase.REJECTED ? 0 : 1;
    }

    private static int executeRestoreCurrent(CommandSourceStack source, String file) {
        warnAboutVoxy(source);
        RestoreRequest request = file == null || file.isBlank()
                ? RestoreRequest.latest(callerId(source))
                : RestoreRequest.file(callerId(source), file);
        OperationHandle<RestoreResult> handle = MineBackup.api().restoreCurrent(request);
        observeRestore(source, handle);
        return handle.phase() == OperationPhase.REJECTED ? 0 : 1;
    }

    private static int executeBackupTarget(
            CommandSourceStack source,
            String configId,
            String folder,
            String comment) {
        KnotLinkRequest request = KnotLinkRequest.command("BACKUP")
                .conversation()
                .field("config_id", configId)
                .field("folder", folder);
        if (comment != null && !comment.isBlank()) {
            request.field("comment", comment);
        }
        return executeTarget(source, request);
    }

    private static int executeRestoreTarget(
            CommandSourceStack source,
            String configId,
            String folder,
            String file) {
        if (rejectDedicatedRestore(source)) {
            return 0;
        }
        if (file == null || file.isBlank()) {
            MineBackup.knotLink()
                    .latest(folder)
                    .whenComplete(
                            (ref, error) ->
                                    source.getServer()
                                            .executeIfPossible(
                                                    () -> {
                                                        if (error != null)
                                                            source.sendFailure(
                                                                    Component.translatable(
                                                                            "minebackup.interop.stale_ref"));
                                                        else
                                                            executeRestoreTarget(
                                                                    source, configId, folder, ref);
                                                    }));
            return 1;
        }
        KnotLinkRequest request = KnotLinkRequest.command("RESTORE")
                .conversation()
                .field("config_id", configId)
                .field("folder", folder)
                .field("file", file);
        return executeTarget(source, request);
    }

    private static int executeListConfigs(CommandSourceStack source) {
        return execute(
                source,
                KnotLinkRequest.command("LIST_CONFIGS"),
                response -> {
                    MutableComponent result =
                            Component.translatable("minebackup.message.list_configs.title");
                    String data = response.data();
                    var rows = CommandSuggestions.rows(data);
                    if (rows.isEmpty())
                        result.append(Component.translatable("minebackup.message.list.empty"));
                    for (var row : rows)
                        result.append(
                                Component.translatable(
                                        "minebackup.message.list_configs.entry",
                                        row.get("configRef").getAsString(),
                                        row.get("label").getAsString()));
                    source.sendSuccess(() -> result, false);
                });
    }

    private static int executeListFolders(CommandSourceStack source, String configId) {
        KnotLinkRequest request = KnotLinkRequest.command("LIST_FOLDERS")
                .field("config_id", configId);
        return execute(source, request, response -> {
            MutableComponent result = Component.translatable("minebackup.message.list_folders.title", configId);
            var rows = CommandSuggestions.rows(response.data());
            if (rows.isEmpty()) result.append(Component.translatable("minebackup.message.list.empty"));
            for (var row : rows) result.append(Component.translatable("minebackup.message.list_folders.entry",
                    row.get("targetRef").getAsString(), row.get("label").getAsString()));
            source.sendSuccess(() -> result, false);
        });
    }

    private static int executeListBackups(CommandSourceStack source, String configId, String folder) {
        KnotLinkRequest request = KnotLinkRequest.command("LIST_BACKUPS")
                .field("config_id", configId)
                .field("folder", folder);
        return execute(source, request, response -> {
            var title = Component.translatable("minebackup.message.list_backups.title", configId, folder)
                    .withStyle(ChatFormatting.WHITE, ChatFormatting.BOLD);
            var result = Component.empty().append(title);
            var rows = CommandSuggestions.rows(response.data());
            if (rows.isEmpty()) result.append(Component.translatable("minebackup.message.list.empty"));
            boolean first = true;
            for (var row : rows) {
                String name = CurrentBackupListModel.fileName(row.get("label").getAsString());
                var reference = Component.literal(row.get("backupRef").getAsString()).withStyle(ChatFormatting.GRAY);
                var entry = Component.translatableWithFallback("minebackup.message.list_backups.row", "%s  ·  ID %s",
                        Component.literal(name).withStyle(ChatFormatting.WHITE), reference).withStyle(ChatFormatting.GRAY);
                result.append(first ? "\n" : "\n\n").append(backupHover(entry, name));
                first = false;
            }
            source.sendSuccess(() -> result, false);
        });
    }

    private static int executeListCurrentBackups(CommandSourceStack source, int page) {
        var link = MineBackup.knotLink().client();
        var world = link.world();
        var binding = link.binding();
        MineBackup.api()
                .listCurrentBackupDetails(BackupCatalogRequest.create(callerId(source)))
                .whenComplete((result, error) ->
                        source.getServer().executeIfPossible(() -> {
                            boolean success = error == null && result.outcome() == BackupCatalogResult.Outcome.SUCCESS;
                            var current = link.binding();
                            if (!link.isCurrentWorld(world)
                                    || (current != binding && (success || current != null))
                                    || !canSeeCurrentCatalog(source, current, CommandCapability.BROWSE)) {
                                return;
                            }
                            if (error != null) {
                                MineBackup.LOGGER.warn("Unable to list current-world backups", error);
                                source.sendFailure(
                                        FailureMessages.message(error));
                                return;
                            }
                            if (!success) {
                                sendOperationFailure(source, result.failure());
                                return;
                            }
                            MutableComponent message =
                                    buildCurrentBackupList(
                                            result.entries(),
                                            page,
                                            CommandPermissions.canUse(
                                                    currentSource(source),
                                                    CommandCapability.RESTORE));
                            source.sendSuccess(() -> message, false);
                        }));
        return 1;
    }

    private static MutableComponent buildCurrentBackupList(
            List<BackupDetail> entries,
            int requestedPage,
            boolean canRestore) {
        CurrentBackupListModel.Page page = CurrentBackupListModel.create(
                entries,
                requestedPage,
                ZoneId.systemDefault());
        MutableComponent result = Component.empty().append(Component.translatableWithFallback(
                "minebackup.message.list_current_backups.title",
                "Current-world backups · %s total",
                page.totalEntries()).withStyle(ChatFormatting.WHITE, ChatFormatting.BOLD));

        if (page.rows().isEmpty()) {
            result.append("\n").append(Component.translatableWithFallback(
                    "minebackup.message.list_current_backups.empty", "This world has no backups yet.")
                    .withStyle(ChatFormatting.GRAY));
        } else {
            for (int i = 0; i < page.rows().size(); i++) {
                var row = page.rows().get(i);
                var entry = Component.empty();
                if (canRestore) entry.append(currentRestoreButton(row)).append("  ");
                entry.append(currentBackupLabel(row));
                result.append(i == 0 ? "\n" : "\n\n").append(backupHover(entry, row.fileName()));
            }
        }

        if (page.totalPages() > 1) {
            result.append("\n\n");
            if (page.hasPrevious()) {
                result.append(pageLink("minebackup.message.list_current_backups.previous",
                        "[Previous]", page.currentPage() - 1)).append("  ");
            }
            result.append(Component.translatableWithFallback("minebackup.message.list_current_backups.page",
                    "Page %s/%s", page.currentPage(), page.totalPages()).withStyle(ChatFormatting.GRAY));
            if (page.hasNext()) {
                result.append("  ").append(pageLink("minebackup.message.list_current_backups.next",
                        "[Next]", page.currentPage() + 1));
            }
        }
        return result;
    }

    private static MutableComponent currentBackupLabel(CurrentBackupListModel.Row row) {
        var label = Component.empty()
                .append(row.timeLabel().withStyle(row.text().timestamp().isPresent()
                        ? ChatFormatting.WHITE : ChatFormatting.GRAY));
        String comment = row.chatComment();
        if (!comment.isEmpty()) {
            label.append(Component.literal("  ·  ").withStyle(ChatFormatting.GRAY))
                    .append(Component.literal(comment).withStyle(ChatFormatting.GRAY));
        }
        return label.append(Component.literal(row.suffix()).withStyle(ChatFormatting.GRAY));
    }

    private static MutableComponent backupHover(MutableComponent entry, String fileName) {
        return fileName.isEmpty() ? entry : entry.withStyle(style ->
                style.withHoverEvent(new HoverEvent.ShowText(Component.literal(fileName))));
    }

    private static MutableComponent currentRestoreButton(CurrentBackupListModel.Row row) {
        return Component.translatableWithFallback("minebackup.message.list_current_backups.restore", "[Restore]")
                .withStyle(style -> style.withColor(ChatFormatting.AQUA)
                        .withClickEvent(new ClickEvent.RunCommand(row.restoreCommand())));
    }

    private static MutableComponent pageLink(String translationKey, String fallback, int targetPage) {
        String command = "/mb list backups current " + targetPage;
        return Component.translatableWithFallback(translationKey, fallback).withStyle(style -> style
                .withColor(ChatFormatting.AQUA)
                .withUnderlined(true)
                .withClickEvent(new ClickEvent.RunCommand(command))
                .withHoverEvent(new HoverEvent.ShowText(
                        Component.translatableWithFallback(translationKey, fallback))));
    }

    private static int executeRestoreConfirm(CommandSourceStack source) {
        RestoreControlResult result = MineBackup.confirmPendingRestore();
        if (result == RestoreControlResult.CONFIRMED) {
            return 1;
        }
        source.sendFailure(Component.translatable("minebackup.message.restore.countdown.not_pending"));
        return 0;
    }

    private static int executeRestoreStop(CommandSourceStack source) {
        RestoreControlResult result = MineBackup.cancelPendingRestore();
        if (result == RestoreControlResult.CANCELLED) {
            return 1;
        }
        source.sendFailure(Component.translatable("minebackup.message.restore.countdown.not_pending"));
        return 0;
    }

    private static int executeAutoStart(
            CommandSourceStack source,
            int minutes,
            CurrentWorldAutomationMode mode) {
        AutomationUpdateResult result = MineBackup.startCurrentWorldAutomation(
                Duration.ofMinutes(minutes), mode);
        if (!result.success()) {
            sendAutoFailure(source, result);
            return 0;
        }
        source.sendSuccess(
                () -> Component.translatable(
                        mode == CurrentWorldAutomationMode.BACKUP
                                ? "minebackup.message.auto.started"
                                : "minebackup.message.auto.remind_started",
                        minutes),
                true);
        return 1;
    }

    private static int executeAutoStop(CommandSourceStack source) {
        AutomationUpdateResult result = MineBackup.stopCurrentWorldAutomation();
        if (!result.success()) {
            sendAutoFailure(source, result);
            return 0;
        }
        source.sendSuccess(
                () -> Component.translatable("minebackup.message.auto.stopped"),
                true);
        return 1;
    }

    private static int executeAutoStatus(CommandSourceStack source) {
        CurrentWorldAutomationState state = MineBackup.api().currentWorldAutomation();
        if (!state.currentWorldAvailable()) {
            source.sendFailure(Component.translatable("minebackup.message.auto.status.no_world"));
            return 0;
        }
        Component world = state.worldName().<Component>map(Component::literal).orElseGet(() ->
                Component.translatable("minebackup.message.unknown_world"));
        if (state.mode() == CurrentWorldAutomationMode.OFF) {
            source.sendSuccess(
                    () -> Component.translatable("minebackup.message.auto.status.disabled", world),
                    false);
            return 1;
        }
        String modeKey = state.mode() == CurrentWorldAutomationMode.BACKUP
                ? "minebackup.message.auto.mode.backup"
                : "minebackup.message.auto.mode.remind";
        long minutes = state.interval().orElseThrow().toMinutes();
        Component nextRun = state.nextRun()
                .<Component>map(time -> Component.literal(AUTOMATION_TIME_FORMAT.format(time)))
                .orElseGet(() -> Component.translatable(
                        "minebackup.message.auto.status.next_pending"));
        source.sendSuccess(
                () -> Component.translatable(
                        "minebackup.message.auto.status.enabled",
                        world,
                        Component.translatable(modeKey),
                        minutes,
                        nextRun),
                false);
        return 1;
    }

    private static void observeBackup(
            CommandSourceStack source,
            OperationHandle<BackupResult> handle) {
        handle.completion()
                .thenAccept(
                        result ->
                                source.getServer()
                                        .executeIfPossible(
                                                () -> {
                                                    if (MineBackup.presented(handle.id())) return;
                                                    if (result.outcome()
                                                                    == BackupResult.Outcome.REJECTED
                                                            || result.outcome()
                                                                    == BackupResult.Outcome
                                                                            .FAILED) {
                                                        sendOperationFailure(
                                                                source, result.failure());
                                                    }
                                                }));
    }

    private static void observeRestore(
            CommandSourceStack source,
            OperationHandle<RestoreResult> handle) {
        handle.completion().thenAccept(result -> source.getServer().executeIfPossible(() -> {
            if (MineBackup.presented(handle.id())) return;
            if (result.outcome() == RestoreResult.Outcome.REJECTED
                    || result.outcome() == RestoreResult.Outcome.FAILED) {
                sendOperationFailure(source, result.failure());
            }
        }));
    }

    private static void sendAutoFailure(CommandSourceStack source, AutomationUpdateResult result) {
        sendOperationFailure(source, result.failure());
    }

    private static void sendOperationFailure(
            CommandSourceStack source,
            Optional<OperationFailure> failure) {
        failure.ifPresent(value -> MineBackup.LOGGER.warn("MineBackup operation failed: {}: {}", value.code(), value.message()));
        source.sendFailure(Component.translatable(
                "minebackup.message.command.fail",
                FailureMessages.message(failure)));
    }

    static String callerId(CommandSourceStack source) {
        ServerPlayer player = source.getPlayer();
        return player == null
                ? "minebackup:console"
                : "minebackup:player:" + player.getGameProfile().id();
    }

    private static int execute(
            CommandSourceStack source,
            KnotLinkRequest request,
            Consumer<KnotLinkResponse> onSuccess) {
        MineBackup.knotLink()
                .query(request)
                .whenComplete(
                        (response, error) ->
                                source.getServer()
                                        .executeIfPossible(
                                                () -> {
                                                    if (error != null) {
                                                        MineBackup.LOGGER.warn(
                                                                "KnotLink command {} failed",
                                                                request.commandName(),
                                                                error);
                                                        source.sendFailure(
                                                                FailureMessages.message(error));
                                                        return;
                                                    }
                                                    if (!response.isOk()) {
                                                        MineBackup.LOGGER.warn(
                                                                "Backend rejected {}: {}",
                                                                request.commandName(),
                                                                response.displayMessage());
                                                        source.sendFailure(
                                                                Component.translatable(
                                                                        "minebackup.message.command.fail",
                                                                        FailureMessages.detail(
                                                                                new OperationFailure(
                                                                                        OperationFailure
                                                                                                .Code
                                                                                                .BACKEND_REJECTED,
                                                                                        response
                                                                                                .displayMessage()))));
                                                        return;
                                                    }
                                                    onSuccess.accept(response);
                                                }));
        return 1;
    }

    private static int executeTarget(CommandSourceStack source, KnotLinkRequest request) {
        var fields = request.parameters();
        var id = java.util.UUID.fromString((String) fields.get("request_id"));
        MineBackup.trackTarget(id, source, (String) fields.get("folder"), (String) fields.getOrDefault("file", ""));
        return execute(source, request, response -> {
            if ("result_unknown".equals(response.displayMessage()) && !MineBackup.presented(id))
                source.sendSuccess(() -> Component.translatable("minebackup.interop.result_unknown",
                        id.toString().substring(0, 8)), false);
        });
    }

    private static int linkStatus(CommandSourceStack source, Selection action, String choice) {
        var link = MineBackup.knotLink().client();
        var world = link.world();
        var read = link.choose(world, action, choice, projectAccess(source, world, false, 0));
        read.whenComplete(
                (status, error) ->
                        source.getServer()
                                .executeIfPossible(
                                        () -> {
                                            if (error != null)
                                                source.sendFailure(
                                                        Component.translatable(
                                                                "minebackup.interop.unverified"));
                                            else {
                                                source.sendSuccess(
                                                        () ->
                                                                FailureMessages.status(status.code(), status.detail()),
                                                        false);
                                                var pref = link.preference();
                                                var bound = link.binding();
                                                if (bound != null && bound.id() != null)
                                                    source.sendSuccess(() -> Component.translatable("minebackup.project.current", bound.choice().display()), false);
                                                source.sendSuccess(() -> Component.translatable(pref.fixed() ? "minebackup.project.fixed" : "minebackup.project.ask", pref.pinnedLabel()), false);
                                                if(link.latest()!=null)source.sendSuccess(()->FailureMessages.observation(link.latest()),false);
                                                if ((!status.code().equals("connected") || status.choices().size() > 1) && CommandPermissions.canUse(source, CommandCapability.TARGET_RESTORE)) {
                                                    for (var candidate : status.choices()) {
                                                        var command = "/mb status select " + candidate.key();
                                                        source.sendSuccess(() -> projectName(candidate).copy().withStyle(style -> style
                                                                .withClickEvent(new ClickEvent.SuggestCommand(command))
                                                                .withHoverEvent(new HoverEvent.ShowText(Component.literal(command)))), false);
                                                    }
                                                }
                                            }
                                        }));
        return 1;
    }

    private static int sendHelp(CommandSourceStack source) {
        source.sendSuccess(() -> CommandHelpRegistry.buildRootHelp(source), false);
        return 1;
    }

    private static boolean saveCurrentWorld(CommandSourceStack source) {
        source.sendSuccess(() -> Component.translatable("minebackup.message.save.start"), false);
        if (LocalSaveCoordinator.save(source.getServer())) {
            source.sendSuccess(() -> Component.translatable("minebackup.message.save.success"), false);
            return true;
        }
        source.sendFailure(Component.translatable("minebackup.message.save.fail"));
        return false;
    }

    private static boolean rejectDedicatedRestore(CommandSourceStack source) {
        if (!source.getServer().isDedicatedServer()) {
            return false;
        }
        source.sendFailure(Component.translatable("minebackup.message.restore.unsupported_dedicated"));
        return true;
    }

    private static void warnAboutVoxy(CommandSourceStack source) {
        if (Files.isDirectory(source.getServer().getWorldPath(LevelResource.ROOT).resolve("voxy"))) {
            source.sendSystemMessage(Component.translatable("minebackup.message.command.voxy_may_cause_issues"));
        }
    }

}
