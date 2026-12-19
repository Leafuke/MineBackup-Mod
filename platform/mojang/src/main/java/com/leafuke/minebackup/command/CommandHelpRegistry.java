package com.leafuke.minebackup.command;

import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

import static com.leafuke.minebackup.command.HelpCatalog.*;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;

public final class CommandHelpRegistry {
    private CommandHelpRegistry() {
    }

    public static CompletableFuture<Suggestions> suggestCommands(
            CommandSourceStack source,
            SuggestionsBuilder builder) {
        String remaining = builder.getRemaining().toLowerCase(Locale.ROOT);
        for (HelpEntry entry : ENTRIES) {
            if (visible(entry, capability -> CommandPermissions.canUse(source, capability))
                    && entry.path().startsWith(remaining)) {
                builder.suggest(entry.path(),
                        Component.translatable(entry.summaryKey()));
            }
        }
        return CompletableFuture.completedFuture(builder.build());
    }

    public static Component buildRootHelp(CommandSourceStack source) {
        MutableComponent text = Component.translatable("minebackup.help.root.title");
        for (HelpEntry entry : ENTRIES) {
            if (!visible(entry, capability -> CommandPermissions.canUse(source, capability))) {
                continue;
            }
            text.append(Component.translatable(
                    "minebackup.help.root.entry",
                    "/mb " + entry.path() + formatUsage(entry.usage()),
                    Component.translatable(entry.summaryKey())));
        }
        text.append(Component.translatable("minebackup.help.root.footer"));
        return text;
    }

    public static Component buildCommandHelp(
            CommandSourceStack source,
            String requestedPath) {
        HelpEntry entry = find(requestedPath);
        if (entry == null || !visible(entry, capability -> CommandPermissions.canUse(source, capability))) {
            return Component.translatable("minebackup.help.command.unknown", requestedPath);
        }

        MutableComponent text = Component.translatable("minebackup.help.command.title", entry.path());
        text.append(Component.translatable(
                "minebackup.help.command.summary",
                Component.translatable(entry.summaryKey())));
        text.append(Component.translatable(
                "minebackup.help.command.usage",
                "/mb " + entry.path() + formatUsage(entry.usage())));
        text.append(Component.translatable("minebackup.help.command.example", entry.example()));
        return text;
    }

    static List<String> visiblePaths(Predicate<CommandCapability> allowed) {
        return HelpCatalog.visiblePaths(allowed);
    }
}
