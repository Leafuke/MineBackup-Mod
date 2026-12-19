package com.leafuke.minebackup.runtime;

import com.leafuke.minebackup.api.v2.CurrentWorldAutomationState;
import com.leafuke.minebackup.config.Config.JoinStatusNotificationMode;
import com.leafuke.minebackup.compat.TextEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;

import java.util.Optional;

final class AutomationWelcomeMessage {
    private AutomationWelcomeMessage() {
    }

    static Optional<MutableComponent> build(
            CurrentWorldAutomationState state,
            JoinStatusNotificationMode notificationMode,
            boolean canManage) {
        return WelcomeModel.of(state, notificationMode, canManage).map(model -> {
            var message = model.modeKey().isEmpty() ? Component.translatable(model.key())
                    : Component.translatable(model.key(), Component.translatable(model.modeKey()), model.minutes(),
                            model.next().<Component>map(Component::literal).orElseGet(() ->
                                    Component.translatable("minebackup.message.auto.status.next_pending")));
            for (var control : model.buttons()) {
                var color = switch (control.name()) {
                    case "enable" -> ChatFormatting.GREEN;
                    case "disable" -> ChatFormatting.RED;
                    default -> ChatFormatting.YELLOW;
                };
                var event = control.run() ? TextEvents.runCommand(control.command()) : TextEvents.suggestCommand(control.command());
                message.append(Component.literal(" ")).append(button(control.name(), color, event));
            }
            return message;
        });
    }

    private static MutableComponent button(String name, ChatFormatting color, ClickEvent action) {
        String key = "minebackup.message.auto.welcome.button." + name;
        HoverEvent hover = TextEvents.showText(Component.translatable(key + ".hover"));
        return Component.translatable(key).withStyle(style -> {
            style = style.withColor(color);
            if (action != null) {
                style = style.withClickEvent(action);
            }
            if (hover != null) {
                style = style.withHoverEvent(hover);
            }
            return style;
        });
    }
}
