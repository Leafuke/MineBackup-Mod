package com.leafuke.minebackup.command;

import com.mojang.brigadier.suggestion.SuggestionProvider;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import net.fabricmc.fabric.api.permission.v1.PermissionContext;
import net.fabricmc.fabric.api.permission.v1.PermissionPredicates;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.suggestions.SuggestionProviders;
import net.minecraft.server.level.ServerPlayer;

import java.util.concurrent.CompletableFuture;
import java.util.function.BiFunction;
import java.util.function.Predicate;

final class CommandRegistration {
    private CommandRegistration() {
    }

    static Predicate<CommandSourceStack> require(CommandCapability capability) {
        return require(source -> CommandPermissions.canUse(source, capability));
    }

    static Predicate<CommandSourceStack> require(Predicate<CommandSourceStack> permission) {
        return PermissionPredicates.custom(context -> {
            CommandSourceStack source = commandSource(context);
            return source != null && permission.test(source);
        }, false);
    }

    static SuggestionProvider<CommandSourceStack> suggestForPlayer(
            BiFunction<CommandSourceStack, SuggestionsBuilder, CompletableFuture<Suggestions>> suggestions) {
        return SuggestionProviders.serverOnly((server, context, builder) -> {
            if (context.getSource().entity() instanceof ServerPlayer player) {
                return suggestions.apply(player.createCommandSourceStack(), builder);
            }
            return builder.buildFuture();
        });
    }

    private static CommandSourceStack commandSource(PermissionContext context) {
        // Fabric's entity context may expose the player's output under this key.
        Object source = context.get(PermissionContext.COMMAND_SOURCE_STACK);
        if (source instanceof CommandSourceStack stack) {
            return stack;
        }
        return context.get(PermissionContext.ENTITY) instanceof ServerPlayer player
                ? player.createCommandSourceStack() : null;
    }
}
