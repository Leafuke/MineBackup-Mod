package com.leafuke.minebackup.command;

import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.text.Text;
import net.minecraft.text.MutableText;

import static com.leafuke.minebackup.command.HelpCatalog.*;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;

public final class CommandHelpRegistry {
    private CommandHelpRegistry() {
    }

    public static CompletableFuture<Suggestions> suggestCommands(
            ServerCommandSource source,
            SuggestionsBuilder builder) {
        String remaining = builder.getRemaining().toLowerCase(Locale.ROOT);
        for (HelpEntry entry : ENTRIES) {
            if (visible(entry, capability -> CommandPermissions.canUse(source, capability))
                    && entry.path().startsWith(remaining)) {
                builder.suggest(entry.path(),
                        Text.translatable(entry.summaryKey()));
            }
        }
        return CompletableFuture.completedFuture(builder.build());
    }

    public static Text buildRootHelp(ServerCommandSource source) {
        MutableText text = Text.translatable("minebackup.help.root.title");
        for (HelpEntry entry : ENTRIES) {
            if (!visible(entry, capability -> CommandPermissions.canUse(source, capability))) {
                continue;
            }
            text.append(Text.translatable(
                    "minebackup.help.root.entry",
                    "/mb " + entry.path() + formatUsage(entry.usage()),
                    Text.translatable(entry.summaryKey())));
        }
        text.append(Text.translatable("minebackup.help.root.footer"));
        return text;
    }

    public static Text buildCommandHelp(ServerCommandSource source, String requestedPath) {
        HelpEntry entry = find(requestedPath);
        if (entry == null || !visible(entry, capability -> CommandPermissions.canUse(source, capability))) {
            return Text.translatable("minebackup.help.command.unknown", requestedPath);
        }

        MutableText text = Text.translatable("minebackup.help.command.title", entry.path());
        text.append(Text.translatable(
                "minebackup.help.command.summary",
                Text.translatable(entry.summaryKey())));
        text.append(Text.translatable(
                "minebackup.help.command.usage",
                "/mb " + entry.path() + formatUsage(entry.usage())));
        text.append(Text.translatable("minebackup.help.command.example", entry.example()));
        return text;
    }

    static List<String> visiblePaths(Predicate<CommandCapability> allowed) {
        return HelpCatalog.visiblePaths(allowed);
    }
}
