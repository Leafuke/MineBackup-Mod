package com.leafuke.minebackup.command;

import com.leafuke.minebackup.compat.TextEvents;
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

import net.minecraft.util.Formatting;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.server.command.CommandManager;
import net.minecraft.text.Text;
import net.minecraft.text.MutableText;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.WorldSavePath;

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

    public static void register(CommandDispatcher<ServerCommandSource> dispatcher) {
        dispatcher.register(CommandManager.literal("mb")
                .requires(CommandPermissions::hasAnyAccess)
                .executes(context -> sendHelp(context.getSource()))
                .then(statusCommand())
                .then(CloudCommands.commands())
                .then(BackupBrowser.actions())
                .then(CheckoutCommands.checkout())
                .then(CheckoutCommands.action())
                .then(CommandManager.literal("choose")
                        .requires(Command::canChooseBackup)
                        .then(CommandManager.argument("ticket", StringArgumentType.word())
                                .then(CommandManager.argument("option", IntegerArgumentType.integer(0))
                                        .executes(c -> chooseBackup(c.getSource(), StringArgumentType.getString(c, "ticket"),
                                                IntegerArgumentType.getInteger(c, "option"))))))
                .then(CommandManager.literal("help")
                        .executes(context -> sendHelp(context.getSource()))
                        .then(CommandManager.argument("command", StringArgumentType.greedyString())
                                .suggests((context, builder) -> CommandHelpRegistry.suggestCommands(
                                        context.getSource(), builder))
                                .executes(context -> {
                                    String command = StringArgumentType.getString(context, "command");
                                    context.getSource().sendFeedback(
                                            () -> CommandHelpRegistry.buildCommandHelp(
                                                    context.getSource(), command),
                                            false);
                                    return 1;
                                })))
                .then(CommandManager.literal("save")
                        .requires(source -> CommandPermissions.canUse(
                                source, CommandCapability.BACKUP))
                        .executes(context -> saveCurrentWorld(context.getSource()) ? 1 : 0))
                .then(CommandManager.literal("backup")
                        .requires(source -> CommandPermissions.canUse(
                                source, CommandCapability.BACKUP))
                        .executes(context -> executeBackupCurrent(context.getSource(), null))
                        .then(CommandManager.argument("comment", StringArgumentType.greedyString())
                                .executes(context -> executeBackupCurrent(
                                        context.getSource(),
                                        StringArgumentType.getString(context, "comment")))))
                .then(CommandManager.literal("restore")
                        .requires(source -> CommandPermissions.canUse(
                                source, CommandCapability.RESTORE))
                        .executes(context -> executeRestoreCurrent(context.getSource(), null))
                        .then(CommandManager.argument("file", StringArgumentType.string())
                                .suggests((context, builder) ->
                                        CommandSuggestions.suggestCurrentBackups(context.getSource(), builder))
                                .executes(context -> executeRestoreCurrent(
                                        context.getSource(),
                                        StringArgumentType.getString(context, "file")))))
                .then(CommandManager.literal("confirm")
                        .requires(source -> CommandPermissions.canUse(
                                source, CommandCapability.RESTORE))
                        .executes(context -> executeRestoreConfirm(context.getSource())))
                .then(CommandManager.literal("stop")
                        .requires(source -> CommandPermissions.canUse(
                                source, CommandCapability.RESTORE))
                        .executes(context -> executeRestoreStop(context.getSource())))
                .then(buildTargetCommands())
                .then(buildListCommands())
                .then(buildAutoCommands()));
    }

    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<ServerCommandSource> statusCommand() {
        return CommandManager.literal("status")
                .requires(source -> CommandPermissions.canUse(source, CommandCapability.BROWSE))
                .executes(context -> linkStatus(context.getSource(), Selection.REFRESH, ""))
                .then(selectionCommand("select", Selection.SESSION))
                .then(selectionCommand("fix", Selection.FIX))
                .then(CommandManager.literal("ask").requires(Command::canManageProjects)
                        .executes(context -> linkStatus(context.getSource(), Selection.ASK, "")));
    }

    public static boolean canManageProjects(ServerCommandSource source) {
        return CommandPermissions.canUse(source, CommandCapability.BROWSE)
                && CommandPermissions.canUse(source, CommandCapability.TARGET_RESTORE);
    }

    private static boolean canChooseBackup(ServerCommandSource source) {
        return canManageProjects(source) && CommandPermissions.canUse(source, CommandCapability.BACKUP);
    }

    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<ServerCommandSource> selectionCommand(
            String name, Selection action) {
        return CommandManager.literal(name).requires(Command::canManageProjects)
                .then(CommandManager.argument("choice", StringArgumentType.greedyString()).suggests((context, builder) -> {
                    MineBackup.knotLink().client().status().choices().forEach(c -> builder.suggest(c.key()));
                    return builder.buildFuture();
                }).executes(c -> linkStatus(c.getSource(), action, StringArgumentType.getString(c, "choice"))));
    }

    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<ServerCommandSource> buildTargetCommands() {
        return CommandManager.literal("target")
                .then(CommandManager.literal("backup")
                        .requires(source -> CommandPermissions.canUse(
                                source, CommandCapability.TARGET_BACKUP))
                        .then(CommandManager.argument("config_id", StringArgumentType.word())
                                .suggests((context, builder) -> CommandSuggestions.suggestConfigIds(builder))
                                .then(CommandManager.argument("folder", StringArgumentType.string())
                                        .suggests((context, builder) -> CommandSuggestions.suggestFolders(
                                                StringArgumentType.getString(context, "config_id"),
                                                builder))
                                        .executes(context -> executeBackupTarget(
                                                context.getSource(),
                                                StringArgumentType.getString(context, "config_id"),
                                                StringArgumentType.getString(context, "folder"),
                                                null))
                                        .then(CommandManager.argument("comment", StringArgumentType.greedyString())
                                                .executes(context -> executeBackupTarget(
                                                        context.getSource(),
                                                        StringArgumentType.getString(context, "config_id"),
                                                        StringArgumentType.getString(context, "folder"),
                                                        StringArgumentType.getString(context, "comment")))))))
                .then(CommandManager.literal("restore")
                        .requires(source -> CommandPermissions.canUse(
                                source, CommandCapability.TARGET_RESTORE))
                        .then(CommandManager.argument("config_id", StringArgumentType.word())
                                .suggests((context, builder) -> CommandSuggestions.suggestConfigIds(builder))
                                .then(CommandManager.argument("folder", StringArgumentType.string())
                                        .suggests((context, builder) -> CommandSuggestions.suggestFolders(
                                                StringArgumentType.getString(context, "config_id"),
                                                builder))
                                        .then(CommandManager.argument("file", StringArgumentType.string())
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

    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<ServerCommandSource> buildListCommands() {
        return CommandManager.literal("list")
                .requires(source -> CommandPermissions.canUse(
                        source, CommandCapability.BROWSE))
                .then(CommandManager.literal("configs")
                        .executes(context -> executeListConfigs(context.getSource())))
                .then(CommandManager.literal("folders")
                        .then(CommandManager.argument("config_id", StringArgumentType.word())
                                .suggests((context, builder) -> CommandSuggestions.suggestConfigIds(builder))
                                .executes(context -> executeListFolders(
                                        context.getSource(),
                                        StringArgumentType.getString(context, "config_id")))))
                .then(CommandManager.literal("backups")
                        .executes(context -> executeListCurrentBackups(context.getSource(), 1))
                        .then(CommandManager.literal("current")
                                .executes(context -> executeListCurrentBackups(context.getSource(), 1))
                                .then(CommandManager.argument("page", IntegerArgumentType.integer(1))
                                        .executes(context -> executeListCurrentBackups(
                                                context.getSource(),
                                                IntegerArgumentType.getInteger(context, "page")))))
                        .then(CommandManager.argument("config_id", StringArgumentType.word())
                                .suggests((context, builder) -> CommandSuggestions.suggestConfigIds(builder))
                                .then(CommandManager.argument("folder", StringArgumentType.string())
                                        .suggests((context, builder) -> CommandSuggestions.suggestFolders(
                                                StringArgumentType.getString(context, "config_id"),
                                                builder))
                                        .executes(context -> executeListBackups(
                                                context.getSource(),
                                                StringArgumentType.getString(context, "config_id"),
                                                StringArgumentType.getString(context, "folder"))))));
    }

    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<ServerCommandSource> buildAutoCommands() {
        return CommandManager.literal("auto")
                .requires(source -> CommandPermissions.canUse(
                        source, CommandCapability.AUTOMATION))
                .then(CommandManager.literal("start")
                        .then(CommandManager.argument(
                                        "minutes",
                                        IntegerArgumentType.integer(
                                                1,
                                                Config.MAX_AUTO_BACKUP_INTERVAL_MINUTES))
                                .executes(context -> executeAutoStart(
                                        context.getSource(),
                                        IntegerArgumentType.getInteger(context, "minutes"),
                                        CurrentWorldAutomationMode.BACKUP))
                                .then(CommandManager.literal("backup")
                                        .executes(context -> executeAutoStart(
                                                context.getSource(),
                                                IntegerArgumentType.getInteger(context, "minutes"),
                                                CurrentWorldAutomationMode.BACKUP)))
                                .then(CommandManager.literal("remind")
                                        .executes(context -> executeAutoStart(
                                                context.getSource(),
                                                IntegerArgumentType.getInteger(context, "minutes"),
                                                CurrentWorldAutomationMode.REMIND)))))
                .then(CommandManager.literal("stop")
                        .executes(context -> executeAutoStop(context.getSource())))
                .then(CommandManager.literal("status")
                        .executes(context -> executeAutoStatus(context.getSource())));
    }

    private static int executeBackupCurrent(ServerCommandSource source, String comment) {
        var link = MineBackup.knotLink().client();
        var origin = link.world();
        if (origin == null) return startBackup(source, comment, null);
        tickets.discard(ticketOwner(source));
        link.refresh().whenComplete((status, error) -> source.getServer().execute(() -> {
            if (!live(source, origin, false)) return;
            if (error != null) { source.sendError(FailureMessages.message(error)); return; }
            if ("target_selection_required".equals(status.code())) {
                if (!canManageCurrentProjects(source) || !CommandPermissions.canUseCurrent(source, CommandCapability.BACKUP)) {
                    source.sendError(Text.translatable("minebackup.project.ask_admin"));
                    return;
                }
                var choices = status.choices().stream().filter(c -> !c.target().isEmpty()).toList();
                var ticket = tickets.offer(ticketOwner(source), origin, comment, choices, System.nanoTime());
                source.sendFeedback(() -> Text.translatable("minebackup.project.prompt", choices.size()), false);
                for (int i = 0; i < choices.size(); i++)
                    choiceButton(source, ticket.id(), i + 1, projectName(choices.get(i)));
                choiceButton(source, ticket.id(), 0, Text.translatable("gui.cancel"));
            } else if ("connected".equals(status.code())) {
                var expected = link.binding();
                if (expected != null && expected.world() == origin) startBackup(source, comment, expected);
                else source.sendError(FailureMessages.status("stale_binding", ""));
            } else source.sendError(FailureMessages.status(status.code(), status.detail()));
        }));
        return 1;
    }

    private static final PendingProjectBackups tickets = new PendingProjectBackups();

    static Object ticketOwner(ServerCommandSource source) {
        if (source.getEntity() != null) return source.getEntity();
        return List.of(source.getServer(), source.getName(), source.getWorld().getRegistryKey(), source.getPosition());
    }

    public static void registerTicketCleanup() {
        CheckoutCommands.registerCleanup();
        BackupBrowser.registerCleanup();
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents.END_SERVER_TICK.register(server ->
                tickets.prune(MineBackup.knotLink().client().world(), owner -> owner instanceof ServerPlayerEntity player
                        && server.getPlayerManager().getPlayer(player.getUuid()) != player, System.nanoTime()));
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.SERVER_STOPPING.register(server -> tickets.clear());
    }

    private static boolean canManageCurrentProjects(ServerCommandSource source) {
        return CommandPermissions.canUseCurrent(source, CommandCapability.BROWSE)
                && CommandPermissions.canUseCurrent(source, CommandCapability.TARGET_RESTORE);
    }

    static boolean canSeeCurrentCatalog(
            ServerCommandSource source, InteropClient.Binding binding, CommandCapability capability) {
        var player = source.getPlayer();
        return MineBackup.knotLink().client().binding() == binding
                && (player == null || source.getServer().getPlayerManager().getPlayer(player.getUuid()) == player)
                && CommandPermissions.canUseCurrent(source, capability);
    }

    private static boolean live(ServerCommandSource source, InteropClient.World origin, boolean manage) {
        var player = source.getPlayer();
        return MineBackup.knotLink().client().isCurrentWorld(origin)
                && (player == null || source.getServer().getPlayerManager().getPlayer(player.getUuid()) == player)
                && CommandPermissions.canUseCurrent(source, CommandCapability.BACKUP)
                && (!manage || canManageCurrentProjects(source));
    }

    static java.util.concurrent.Callable<Boolean> projectAccess(ServerCommandSource source, InteropClient.World world,
            boolean backup, long deadline) {
        return () -> source.getServer().submit(() -> {
            var player = source.getPlayer();
            return MineBackup.knotLink().client().isCurrentWorld(world)
                    && (player == null || source.getServer().getPlayerManager().getPlayer(player.getUuid()) == player)
                    && canManageCurrentProjects(source)
                    && (!backup || System.nanoTime() - deadline < 0
                            && CommandPermissions.canUseCurrent(source, CommandCapability.BACKUP));
        }).get(5, java.util.concurrent.TimeUnit.SECONDS);
    }

    private static Text projectName(InteropClient.Choice choice) {
        return Text.literal(choice.display() + " · ").append(Text.translatable("minebackup.project.scope." + choice.scope()));
    }

    private static void choiceButton(ServerCommandSource source, String ticket, int index, Text label) {
        String command = "/mb choose " + ticket + " " + index;
        source.sendFeedback(() -> source.getPlayer() == null ? label.copy().append("  " + command)
                : label.copy().styled(s -> s.withClickEvent(TextEvents.runCommand(command)).withUnderline(true)), false);
    }

    private static int chooseBackup(ServerCommandSource source, String id, int option) {
        var link = MineBackup.knotLink().client();
        var ticket = tickets.take(ticketOwner(source), id, link.world(), option, System.nanoTime());
        if (ticket == null || !live(source, ticket.world(), true)) {
            source.sendError(Text.translatable("minebackup.project.expired"));
            return 0;
        }
        if (option == 0) {
            source.sendFeedback(() -> Text.translatable("minebackup.project.cancelled"), false);
            return 1;
        }
        var chosen = ticket.choices().get(option - 1);
        link.choose(ticket.world(), Selection.SESSION, chosen.key(), chosen.scope(), projectAccess(source, ticket.world(), true, ticket.deadline())).whenComplete((result, error) ->
                source.getServer().execute(() -> {
                    if (!live(source, ticket.world(), true)) return;
                    if (error != null) { source.sendError(FailureMessages.message(error)); return; }
                    var bound = link.binding();
                    if ("connected".equals(result.code()) && bound != null && bound.choice().key().equals(chosen.key())
                            && !ticket.expired(System.nanoTime())) startBackup(source, ticket.comment(), bound);
                    else source.sendError(FailureMessages.status(result.code().equals("connected") ? "stale_binding" : result.code(), result.detail()));
                }));
        return 1;
    }

    private static int startBackup(ServerCommandSource source, String comment, InteropClient.Binding expected) {
        OperationHandle<BackupResult> handle = MineBackup.backupSelected(BackupRequest.create(callerId(source), comment), expected);
        observeBackup(source, handle);
        return handle.phase() == OperationPhase.REJECTED ? 0 : 1;
    }

    private static int executeRestoreCurrent(ServerCommandSource source, String file) {
        return executeRestoreCurrent(source, file, null);
    }

    static int executeRestoreCurrent(ServerCommandSource source, String file, InteropClient.Binding expected) {
        warnAboutVoxy(source);
        var binding = expected == null ? MineBackup.knotLink().client().binding() : expected;
        var request = BackupActions.restore(callerId(source), file, binding);
        if (request.parameters().containsKey("allow_cloud_download")) expected = binding;
        OperationHandle<RestoreResult> handle = MineBackup.restoreSelected(request, expected);
        observeRestore(source, handle);
        return handle.phase() == OperationPhase.REJECTED ? 0 : 1;
    }

    private static int executeBackupTarget(
            ServerCommandSource source,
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
            ServerCommandSource source,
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
                                            .execute(
                                                    () -> {
                                                        if (error != null)
                                                            source.sendError(
                                                                    Text.translatable(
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

    private static int executeListConfigs(ServerCommandSource source) {
        return execute(
                source,
                KnotLinkRequest.command("LIST_CONFIGS"),
                response -> {
                    MutableText result =
                            Text.translatable("minebackup.message.list_configs.title");
                    String data = response.data();
                    var rows = CommandSuggestions.rows(data);
                    if (rows.isEmpty())
                        result.append(Text.translatable("minebackup.message.list.empty"));
                    for (var row : rows)
                        result.append(
                                Text.translatable(
                                        "minebackup.message.list_configs.entry",
                                        row.get("configRef").getAsString(),
                                        row.get("label").getAsString()));
                    source.sendFeedback(() -> result, false);
                });
    }

    private static int executeListFolders(ServerCommandSource source, String configId) {
        KnotLinkRequest request = KnotLinkRequest.command("LIST_FOLDERS")
                .field("config_id", configId);
        return execute(source, request, response -> {
            MutableText result = Text.translatable("minebackup.message.list_folders.title", configId);
            var rows = CommandSuggestions.rows(response.data());
            if (rows.isEmpty()) result.append(Text.translatable("minebackup.message.list.empty"));
            for (var row : rows) result.append(Text.translatable("minebackup.message.list_folders.entry",
                    row.get("targetRef").getAsString(), row.get("label").getAsString()));
            source.sendFeedback(() -> result, false);
        });
    }

    private static int executeListBackups(ServerCommandSource source, String configId, String folder) {
        KnotLinkRequest request = KnotLinkRequest.command("LIST_BACKUPS")
                .field("config_id", configId)
                .field("folder", folder);
        return execute(source, request, response -> {
            var title = Text.translatable("minebackup.message.list_backups.title", configId, folder)
                    .formatted(Formatting.WHITE, Formatting.BOLD);
            var result = Text.empty().append(title);
            var rows = CommandSuggestions.rows(response.data());
            if (rows.isEmpty()) result.append(Text.translatable("minebackup.message.list.empty"));
            boolean first = true;
            for (var row : rows) {
                String name = CurrentBackupListModel.fileName(row.get("label").getAsString());
                var reference = Text.literal(row.get("backupRef").getAsString()).formatted(Formatting.GRAY);
                var entry = Text.translatableWithFallback("minebackup.message.list_backups.row", "%s  ·  ID %s",
                        Text.literal(name).formatted(Formatting.WHITE), reference).formatted(Formatting.GRAY);
                result.append(first ? "\n" : "\n\n").append(backupHover(entry, name));
                first = false;
            }
            source.sendFeedback(() -> result, false);
        });
    }

    private static int executeListCurrentBackups(ServerCommandSource source, int page) {
        return BackupBrowser.open(source, false, page);
    }

    static MutableText currentBackupLabel(CurrentBackupListModel.Row row) {
        var label = Text.empty()
                .append(BackupLabels.time(row).formatted(row.text().timestamp().isPresent()
                        ? Formatting.WHITE : Formatting.GRAY));
        String comment = row.chatComment();
        if (!comment.isEmpty()) {
            label.append(Text.literal("  ·  ").formatted(Formatting.GRAY))
                    .append(Text.literal(comment).formatted(Formatting.GRAY));
        }
        return label.append(Text.literal(row.suffix()).formatted(Formatting.GRAY));
    }

    private static MutableText backupHover(MutableText entry, String fileName) {
        return fileName.isEmpty() ? entry : entry.styled(style ->
                style.withHoverEvent(TextEvents.showText(Text.literal(fileName))));
    }

    private static int executeRestoreConfirm(ServerCommandSource source) {
        RestoreControlResult result = MineBackup.confirmPendingRestore();
        if (result == RestoreControlResult.CONFIRMED) {
            return 1;
        }
        source.sendError(Text.translatable("minebackup.message.restore.countdown.not_pending"));
        return 0;
    }

    private static int executeRestoreStop(ServerCommandSource source) {
        RestoreControlResult result = MineBackup.cancelPendingRestore();
        if (result == RestoreControlResult.CANCELLED) {
            return 1;
        }
        source.sendError(Text.translatable("minebackup.message.restore.countdown.not_pending"));
        return 0;
    }

    private static int executeAutoStart(
            ServerCommandSource source,
            int minutes,
            CurrentWorldAutomationMode mode) {
        AutomationUpdateResult result = MineBackup.startCurrentWorldAutomation(
                Duration.ofMinutes(minutes), mode);
        if (!result.success()) {
            sendAutoFailure(source, result);
            return 0;
        }
        source.sendFeedback(
                () -> Text.translatable(
                        mode == CurrentWorldAutomationMode.BACKUP
                                ? "minebackup.message.auto.started"
                                : "minebackup.message.auto.remind_started",
                        minutes),
                true);
        return 1;
    }

    private static int executeAutoStop(ServerCommandSource source) {
        AutomationUpdateResult result = MineBackup.stopCurrentWorldAutomation();
        if (!result.success()) {
            sendAutoFailure(source, result);
            return 0;
        }
        source.sendFeedback(
                () -> Text.translatable("minebackup.message.auto.stopped"),
                true);
        return 1;
    }

    private static int executeAutoStatus(ServerCommandSource source) {
        CurrentWorldAutomationState state = MineBackup.api().currentWorldAutomation();
        if (!state.currentWorldAvailable()) {
            source.sendError(Text.translatable("minebackup.message.auto.status.no_world"));
            return 0;
        }
        Text world = state.worldName().<Text>map(Text::literal).orElseGet(() ->
                Text.translatable("minebackup.message.unknown_world"));
        if (state.mode() == CurrentWorldAutomationMode.OFF) {
            source.sendFeedback(
                    () -> Text.translatable("minebackup.message.auto.status.disabled", world),
                    false);
            return 1;
        }
        String modeKey = state.mode() == CurrentWorldAutomationMode.BACKUP
                ? "minebackup.message.auto.mode.backup"
                : "minebackup.message.auto.mode.remind";
        long minutes = state.interval().orElseThrow().toMinutes();
        Text nextRun = state.nextRun()
                .<Text>map(time -> Text.literal(AUTOMATION_TIME_FORMAT.format(time)))
                .orElseGet(() -> Text.translatable(
                        "minebackup.message.auto.status.next_pending"));
        source.sendFeedback(
                () -> Text.translatable(
                        "minebackup.message.auto.status.enabled",
                        world,
                        Text.translatable(modeKey),
                        minutes,
                        nextRun),
                false);
        return 1;
    }

    private static void observeBackup(
            ServerCommandSource source,
            OperationHandle<BackupResult> handle) {
        handle.completion()
                .thenAccept(
                        result ->
                                source.getServer()
                                        .execute(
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
            ServerCommandSource source,
            OperationHandle<RestoreResult> handle) {
        handle.completion().thenAccept(result -> source.getServer().execute(() -> {
            if (MineBackup.presented(handle.id())) return;
            if (result.outcome() == RestoreResult.Outcome.REJECTED
                    || result.outcome() == RestoreResult.Outcome.FAILED) {
                sendOperationFailure(source, result.failure());
            }
        }));
    }

    private static void sendAutoFailure(ServerCommandSource source, AutomationUpdateResult result) {
        sendOperationFailure(source, result.failure());
    }

    static void sendOperationFailure(
            ServerCommandSource source,
            Optional<OperationFailure> failure) {
        failure.ifPresent(value -> MineBackup.LOGGER.warn("MineBackup operation failed: {}: {}", value.code(), value.message()));
        source.sendError(Text.translatable(
                "minebackup.message.command.fail",
                FailureMessages.message(failure)));
    }

    static String callerId(ServerCommandSource source) {
        ServerPlayerEntity player = source.getPlayer();
        return player == null
                ? "minebackup:console"
                : "minebackup:player:" + player.getGameProfile().getId();
    }

    private static int execute(
            ServerCommandSource source,
            KnotLinkRequest request,
            Consumer<KnotLinkResponse> onSuccess) {
        MineBackup.knotLink()
                .query(request)
                .whenComplete(
                        (response, error) ->
                                source.getServer()
                                        .execute(
                                                () -> {
                                                    if (error != null) {
                                                        MineBackup.LOGGER.warn(
                                                                "KnotLink command {} failed",
                                                                request.commandName(),
                                                                error);
                                                        source.sendError(
                                                                FailureMessages.message(error));
                                                        return;
                                                    }
                                                    if (!response.isOk()) {
                                                        MineBackup.LOGGER.warn(
                                                                "Backend rejected {}: {}",
                                                                request.commandName(),
                                                                response.displayMessage());
                                                        source.sendError(
                                                                Text.translatable(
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

    private static int executeTarget(ServerCommandSource source, KnotLinkRequest request) {
        var fields = request.parameters();
        var id = java.util.UUID.fromString((String) fields.get("request_id"));
        MineBackup.trackTarget(id, source, (String) fields.get("folder"), (String) fields.getOrDefault("file", ""));
        return execute(source, request, response -> {
            if ("result_unknown".equals(response.displayMessage()) && !MineBackup.presented(id))
                source.sendFeedback(() -> Text.translatable("minebackup.interop.result_unknown",
                        id.toString().substring(0, 8)), false);
        });
    }

    private static int linkStatus(ServerCommandSource source, Selection action, String choice) {
        var link = MineBackup.knotLink().client();
        var world = link.world();
        var read = link.choose(world, action, choice, projectAccess(source, world, false, 0));
        read.whenComplete(
                (status, error) ->
                        source.getServer()
                                .execute(
                                        () -> {
                                            if (error != null)
                                                source.sendError(
                                                        Text.translatable(
                                                                "minebackup.interop.unverified"));
                                            else {
                                                source.sendFeedback(
                                                        () ->
                                                                FailureMessages.status(status.code(), status.detail()),
                                                        false);
                                                var pref = link.preference();
                                                var bound = link.binding();
                                                if (bound != null && bound.id() != null)
                                                    source.sendFeedback(() -> Text.translatable("minebackup.project.current", bound.choice().display()), false);
                                                source.sendFeedback(() -> Text.translatable(pref.fixed() ? "minebackup.project.fixed" : "minebackup.project.ask", pref.pinnedLabel()), false);
                                                if(link.latest()!=null)source.sendFeedback(()->FailureMessages.observation(link.latest()),false);
                                                if ((!status.code().equals("connected") || status.choices().size() > 1) && CommandPermissions.canUse(source, CommandCapability.TARGET_RESTORE)) {
                                                    for (var candidate : status.choices()) {
                                                        var command = "/mb status select " + candidate.key();
                                                        source.sendFeedback(() -> projectName(candidate).copy().styled(style -> style
                                                                .withClickEvent(TextEvents.suggestCommand(command))
                                                                .withHoverEvent(TextEvents.showText(Text.literal(command)))), false);
                                                    }
                                                }
                                            }
                                        }));
        return 1;
    }

    private static int sendHelp(ServerCommandSource source) {
        source.sendFeedback(() -> CommandHelpRegistry.buildRootHelp(source), false);
        return 1;
    }

    private static boolean saveCurrentWorld(ServerCommandSource source) {
        source.sendFeedback(() -> Text.translatable("minebackup.message.save.start"), false);
        if (LocalSaveCoordinator.save(source.getServer())) {
            source.sendFeedback(() -> Text.translatable("minebackup.message.save.success"), false);
            return true;
        }
        source.sendError(Text.translatable("minebackup.message.save.fail"));
        return false;
    }

    private static boolean rejectDedicatedRestore(ServerCommandSource source) {
        if (!source.getServer().isDedicated()) {
            return false;
        }
        source.sendError(Text.translatable("minebackup.message.restore.unsupported_dedicated"));
        return true;
    }

    private static void warnAboutVoxy(ServerCommandSource source) {
        if (Files.isDirectory(source.getServer().getSavePath(WorldSavePath.ROOT).resolve("voxy"))) {
            source.sendMessage(Text.translatable("minebackup.message.command.voxy_may_cause_issues"));
        }
    }

}
