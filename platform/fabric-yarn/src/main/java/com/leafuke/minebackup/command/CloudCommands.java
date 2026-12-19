package com.leafuke.minebackup.command;

import com.leafuke.minebackup.compat.TextEvents;
import com.leafuke.minebackup.MineBackup;
import com.leafuke.minebackup.api.v2.*;
import com.leafuke.minebackup.interop.InteropClient;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.minecraft.server.command.CommandManager;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.text.Text;
import net.minecraft.text.MutableText;
import net.minecraft.util.Formatting;
import java.util.*;
import static com.leafuke.minebackup.command.BackupBrowser.tr;

final class CloudCommands {
    static LiteralArgumentBuilder<ServerCommandSource> commands() {
        return CommandManager.literal("cloud")
                .then(CommandManager.literal("upload").requires(s -> CommandPermissions.canUse(s, CommandCapability.CLOUD_UPLOAD))
                        .executes(c -> BackupBrowser.open(c.getSource(), true, 1))
                        .then(CommandManager.argument("backup", StringArgumentType.string())
                                .suggests((c,b) -> CommandSuggestions.suggestCurrentBackups(c.getSource(),b,CommandCapability.CLOUD_UPLOAD))
                                .executes(c -> uploadSelected(c.getSource(), StringArgumentType.getString(c, "backup")))))
                .then(CommandManager.literal("sync-history").requires(s -> CommandPermissions.canUse(s, CommandCapability.CLOUD_HISTORY_PULL))
                        .executes(c -> submit(c.getSource(), null, MineBackup.knotLink().client().binding())))
                .then(CommandManager.literal("status").requires(s -> CommandPermissions.canUse(s,CommandCapability.CLOUD_UPLOAD)
                        || CommandPermissions.canUse(s,CommandCapability.CLOUD_HISTORY_PULL))
                        .executes(c -> {
                            c.getSource().sendFeedback(() -> tr("status_usage"), false);
                            return 1;
                        })
                        .then(CommandManager.argument("domain", StringArgumentType.word()).then(CommandManager.argument("operation", StringArgumentType.word())
                                .executes(c -> status(c.getSource(), StringArgumentType.getString(c,"domain"), StringArgumentType.getString(c,"operation"))))));
    }

    private static int uploadSelected(ServerCommandSource source, String argument) {
        var binding = MineBackup.knotLink().client().binding();
        if (!available(binding, "cloudUpload")) {
            source.sendError(tr("unavailable"));
            return 0;
        }
        BackupId backup;
        try {
            backup = BackupId.of(argument);
        } catch (IllegalArgumentException invalid) {
            source.sendError(tr("stale"));
            return 0;
        }
        return submit(source, new BackupReference(binding.endpoint().domain(), binding.choice().target(), backup), binding);
    }

    static boolean available(InteropClient.Binding b, String feature) {
        return b != null && b.id() != null && b.choice().capabilities().contains(feature);
    }

    static int submit(ServerCommandSource source, BackupReference backup, InteropClient.Binding b) {
        var permission = backup == null ? CommandCapability.CLOUD_HISTORY_PULL : CommandCapability.CLOUD_UPLOAD;
        if (!available(b,backup == null ? "cloudHistoryPull" : "cloudUpload") || !Command.canSeeCurrentCatalog(source,b,permission)) {
            source.sendError(tr("unavailable")); return 0;
        }
        var handle = MineBackup.cloudSelected(Command.callerId(source), backup, b);
        var query = "/mb cloud status " + b.endpoint().domain() + " " + handle.id();
        var label = b.choice().label();
        if (handle.phase() != OperationPhase.REJECTED) {
            var submitting = tr(backup == null ? "submitting_history" : "submitting_upload", label);
            source.sendFeedback(() -> submitting.append("  ").append(statusLink(source, query)), false);
        }
        handle.completion().whenComplete((result, error) -> source.getServer().execute(() -> {
            if (!Command.canSeeCurrentCatalog(source,b,permission)) return;
            if (error != null) { source.sendError(FailureMessages.message(error)); return; }
            var message = describe(label, result);
            if (result.outcome() == CloudOperationResult.Outcome.UNCONFIRMED) message.append("  ").append(statusLink(source, query));
            source.sendFeedback(() -> message, false);
        }));
        return handle.phase() == OperationPhase.REJECTED ? 0 : 1;
    }

    private static MutableText describe(String label, CloudOperationResult result) {
        var color = switch (result.outcome()) {
            case SUCCEEDED -> Formatting.GREEN;
            case FAILED -> Formatting.RED;
            case UNCONFIRMED, CANCELLED -> Formatting.YELLOW;
        };
        var outcome = tr("outcome." + result.outcome().name().toLowerCase(Locale.ROOT));
        var message = tr("completion", label, outcome.formatted(color));
        result.upload().ifPresent(u -> message.append("\n").append(tr("files", u.backupId().value(), state(u.archive()), state(u.metadata()), state(u.index()))));
        result.history().ifPresent(h -> {
            message.append("\n").append(tr("counts", h.imported(), tr("unit." + h.unit().name().toLowerCase(Locale.ROOT)), h.conflicts()));
            h.duplicates().ifPresent(n -> message.append("  ").append(tr("duplicates",n)));
            h.unmatched().ifPresent(n -> message.append("  ").append(tr("unmatched",n)));
        });
        result.failure().ifPresent(f -> message.append("\n").append(FailureMessages.detail(f)));
        return message;
    }

    private static MutableText statusLink(ServerCommandSource source, String cmd) {
        if (source.getPlayer() == null) return Text.literal(cmd);
        return tr("status").styled(s -> s.withClickEvent(TextEvents.runCommand(cmd))
                .withColor(Formatting.AQUA).withUnderline(true)
                .withHoverEvent(TextEvents.showText(Text.literal(cmd))));
    }
    private static Text state(CloudOperationResult.Publication p) { return tr("publication." + p.name().toLowerCase(Locale.ROOT)); }

    private static int status(ServerCommandSource source, String domain, String operation) {
        var b = MineBackup.knotLink().client().binding();
        UUID id;
        try { id = UUID.fromString(operation); }
        catch (IllegalArgumentException invalid) { source.sendError(tr("stale")); return 0; }
        if (b == null || !b.endpoint().domain().toString().equals(domain)) { source.sendError(tr("stale")); return 0; }
        MineBackup.api().observeOperation(b.endpoint().domain(),id).whenComplete((result,error) -> source.getServer().execute(() -> {
            if (MineBackup.knotLink().client().binding() != b) return;
            var snapshot = error == null ? result.snapshot().orElse(null) : null;
            if (snapshot == null || !snapshot.targetRef().equals(b.choice().target())
                    || !Set.of("cloudUpload","cloudHistoryPull").contains(snapshot.kind())
                    || !Command.canSeeCurrentCatalog(source,b,snapshot.kind().equals("cloudUpload") ? CommandCapability.CLOUD_UPLOAD : CommandCapability.CLOUD_HISTORY_PULL)) {
                source.sendError(tr("unknown",id.toString())); return;
            }
            source.sendFeedback(() -> snapshot.cloudResult().map(r -> describe(b.choice().label(), r))
                    .orElseGet(() -> tr("completion", b.choice().label(), tr("outcome." + snapshot.outcome().orElse(snapshot.state())))), false);
        }));
        return 1;
    }
}
