package com.leafuke.minebackup.command;

import com.leafuke.minebackup.MineBackup;
import com.leafuke.minebackup.api.v2.*;
import com.leafuke.minebackup.interop.InteropClient;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.StringArgument;
import net.minecraft.network.chat.*;

import java.util.*;

import static com.leafuke.minebackup.command.BackupBrowser.tr;
import static com.leafuke.minebackup.command.CommandRegistration.require;
import static com.leafuke.minebackup.command.CommandRegistration.suggestForPlayer;

final class CloudCommands {
    static LiteralArgumentBuilder<CommandSourceStack> commands() {
        return Commands.literal("cloud")
                .then(Commands.literal("upload").requires(require(CommandCapability.CLOUD_UPLOAD))
                        .executes(c -> BackupBrowser.open(c.getSource(), true, 1))
                        .then(Commands.argument("backup", StringArgument.string())
                                .suggests(suggestForPlayer((source, builder) ->
                                        CommandSuggestions.suggestCurrentBackups(source, builder, CommandCapability.CLOUD_UPLOAD)))
                                .executes(c -> uploadSelected(c.getSource(), StringArgument.getString(c, "backup")))))
                .then(Commands.literal("sync-history").requires(require(CommandCapability.CLOUD_HISTORY_PULL))
                        .executes(c -> submit(c.getSource(), null, MineBackup.knotLink().client().binding())))
                .then(Commands.literal("status")
                        .requires(require(source -> CommandPermissions.canUse(source, CommandCapability.CLOUD_UPLOAD)
                                || CommandPermissions.canUse(source, CommandCapability.CLOUD_HISTORY_PULL)))
                        .executes(c -> {
                            c.getSource().sendSuccess(() -> tr("status_usage"), false);
                            return 1;
                        })
                        .then(Commands.argument("domain", StringArgument.word()).then(Commands.argument("operation", StringArgument.word())
                                .executes(c -> status(c.getSource(), StringArgument.getString(c,"domain"), StringArgument.getString(c,"operation"))))));
    }

    private static int uploadSelected(CommandSourceStack source, String argument) {
        var binding = MineBackup.knotLink().client().binding();
        if (!available(binding, "cloudUpload")) {
            source.sendFailure(tr("unavailable"));
            return 0;
        }
        BackupId backup;
        try {
            backup = BackupId.of(argument);
        } catch (IllegalArgumentException invalid) {
            source.sendFailure(tr("stale"));
            return 0;
        }
        return submit(source, new BackupReference(binding.endpoint().domain(), binding.choice().target(), backup), binding);
    }

    static boolean available(InteropClient.Binding b, String feature) {
        return b != null && b.id() != null && b.choice().capabilities().contains(feature);
    }

    static int submit(CommandSourceStack source, BackupReference backup, InteropClient.Binding b) {
        var permission = backup == null ? CommandCapability.CLOUD_HISTORY_PULL : CommandCapability.CLOUD_UPLOAD;
        if (!available(b,backup == null ? "cloudHistoryPull" : "cloudUpload") || !Command.canSeeCurrentCatalog(source,b,permission)) {
            source.sendFailure(tr("unavailable")); return 0;
        }
        var handle = MineBackup.cloudSelected(Command.callerId(source), backup, b);
        var query = "/mb cloud status " + b.endpoint().domain() + " " + handle.id();
        var label = b.choice().label();
        if (handle.phase() != OperationPhase.REJECTED) {
            var submitting = tr(backup == null ? "submitting_history" : "submitting_upload", label);
            source.sendSuccess(() -> submitting.append("  ").append(statusLink(source, query)), false);
        }
        handle.completion().whenComplete((result, error) -> source.getServer().executeIfPossible(() -> {
            if (!Command.canSeeCurrentCatalog(source,b,permission)) return;
            if (error != null) { source.sendFailure(FailureMessages.message(error)); return; }
            var message = describe(label, result);
            if (result.outcome() == CloudOperationResult.Outcome.UNCONFIRMED) message.append("  ").append(statusLink(source, query));
            source.sendSuccess(() -> message, false);
        }));
        return handle.phase() == OperationPhase.REJECTED ? 0 : 1;
    }

    private static MutableComponent describe(String label, CloudOperationResult result) {
        var color = switch (result.outcome()) {
            case SUCCEEDED -> ChatFormatting.GREEN;
            case FAILED -> ChatFormatting.RED;
            case UNCONFIRMED, CANCELLED -> ChatFormatting.YELLOW;
        };
        var outcome = tr("outcome." + result.outcome().name().toLowerCase(Locale.ROOT));
        var message = tr("completion", label, outcome.withStyle(color));
        result.upload().ifPresent(u -> message.append("\n").append(tr("files", u.backupId().value(), state(u.archive()), state(u.metadata()), state(u.index()))));
        result.history().ifPresent(h -> {
            message.append("\n").append(tr("counts", h.imported(), tr("unit." + h.unit().name().toLowerCase(Locale.ROOT)), h.conflicts()));
            h.duplicates().ifPresent(n -> message.append("  ").append(tr("duplicates",n)));
            h.unmatched().ifPresent(n -> message.append("  ").append(tr("unmatched",n)));
        });
        result.failure().ifPresent(f -> message.append("\n").append(FailureMessages.detail(f)));
        return message;
    }

    private static MutableComponent statusLink(CommandSourceStack source, String cmd) {
        if (source.getPlayer() == null) return Component.literal(cmd);
        return tr("status").withStyle(s -> s.withClickEvent(new ClickEvent.RunCommand(cmd))
                .withColor(ChatFormatting.AQUA).withUnderlined(true)
                .withHoverEvent(new HoverEvent.ShowText(Component.literal(cmd))));
    }
    private static Component state(CloudOperationResult.Publication p) { return tr("publication." + p.name().toLowerCase(Locale.ROOT)); }

    private static int status(CommandSourceStack source, String domain, String operation) {
        var b = MineBackup.knotLink().client().binding();
        UUID id;
        try { id = UUID.fromString(operation); }
        catch (IllegalArgumentException invalid) { source.sendFailure(tr("stale")); return 0; }
        if (b == null || !b.endpoint().domain().toString().equals(domain)) { source.sendFailure(tr("stale")); return 0; }
        MineBackup.api().observeOperation(b.endpoint().domain(),id).whenComplete((result,error) -> source.getServer().executeIfPossible(() -> {
            if (MineBackup.knotLink().client().binding() != b) return;
            var snapshot = error == null ? result.snapshot().orElse(null) : null;
            if (snapshot == null || !snapshot.targetRef().equals(b.choice().target())
                    || !Set.of("cloudUpload","cloudHistoryPull").contains(snapshot.kind())
                    || !Command.canSeeCurrentCatalog(source,b,snapshot.kind().equals("cloudUpload") ? CommandCapability.CLOUD_UPLOAD : CommandCapability.CLOUD_HISTORY_PULL)) {
                source.sendFailure(tr("unknown",id.toString())); return;
            }
            source.sendSuccess(() -> snapshot.cloudResult().map(r -> describe(b.choice().label(), r))
                    .orElseGet(() -> tr("completion", b.choice().label(), tr("outcome." + snapshot.outcome().orElse(snapshot.state())))), false);
        }));
        return 1;
    }
}
