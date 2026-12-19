package com.leafuke.minebackup.runtime;

import com.leafuke.minebackup.compat.TextEvents;
import com.leafuke.minebackup.api.v2.CurrentWorldAutomationState;
import com.leafuke.minebackup.config.Config.JoinStatusNotificationMode;
import net.minecraft.util.Formatting;
import net.minecraft.text.ClickEvent;
import net.minecraft.text.Text;
import net.minecraft.text.MutableText;

import java.util.Optional;

final class AutomationWelcomeMessage {
    private AutomationWelcomeMessage() {
    }

    static Optional<MutableText> build(
            CurrentWorldAutomationState state,
            JoinStatusNotificationMode notificationMode,
            boolean canManage) {
        return WelcomeModel.of(state, notificationMode, canManage).map(model -> {
            var message = model.modeKey().isEmpty() ? Text.translatable(model.key())
                    : Text.translatable(model.key(), Text.translatable(model.modeKey()), model.minutes(),
                            model.next().<Text>map(Text::literal).orElseGet(() ->
                                    Text.translatable("minebackup.message.auto.status.next_pending")));
            for (var control : model.buttons()) {
                var color = switch (control.name()) {
                    case "enable" -> Formatting.GREEN;
                    case "disable" -> Formatting.RED;
                    default -> Formatting.YELLOW;
                };
                var event = control.run() ? TextEvents.runCommand(control.command()) : TextEvents.suggestCommand(control.command());
                message.append(Text.literal(" ")).append(button(control.name(), color, event));
            }
            return message;
        });
    }

    private static MutableText button(String name, Formatting color, ClickEvent action) {
        String key = "minebackup.message.auto.welcome.button." + name;
        return Text.translatable(key).styled(style -> style
                .withColor(color)
                .withClickEvent(action)
                .withHoverEvent(TextEvents.showText(Text.translatable(key + ".hover"))));
    }
}
