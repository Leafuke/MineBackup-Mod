package com.leafuke.minebackup.client.gui;

import com.leafuke.minebackup.config.Config;
import com.leafuke.minebackup.config.ConfigDraft;
import com.leafuke.minebackup.config.ConfigField;
import com.leafuke.minebackup.client.LinkStatusScreen;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.MultiLineTextWidget;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.client.gui.layouts.LinearLayout;
import net.minecraft.client.gui.layouts.SpacerElement;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.Iterator;
import java.util.Locale;

public final class MineBackupConfigScreen extends EditorScreen {
    private final ConfigDraft draft = new ConfigDraft(Config.get());
    private ConfigField.Group group = ConfigField.Group.GENERAL;
    private boolean needsRead = !Config.readable();
    private MultiLineTextWidget timingWarning;
    private Button selectedTab;

    public MineBackupConfigScreen(Screen parent) { super(parent, "title"); }

    @Override protected void addHeader(LinearLayout header) {
        Component scope = tr(server != null ? "scope.host" : hostContext() ? "scope.instance" : "scope.client");
        header.addChild(new StringWidget(scope.copy().withStyle(ChatFormatting.GRAY), font));
        LinearLayout tabs = header.addChild(LinearLayout.horizontal().spacing(4));
        ConfigField.Group[] groups = ConfigField.Group.values();
        int tabWidth = (contentWidth - (groups.length - 1) * 4) / groups.length;
        for (ConfigField.Group tab : groups) {
            Component name = tr("group." + tab.name().toLowerCase(Locale.ROOT));
            boolean selected = tab == group;
            Component title = selected ? name.copy().withStyle(ChatFormatting.YELLOW, ChatFormatting.UNDERLINE) : name;
            Button category = Button.builder(title, b -> {
                if (tab == group) return;
                group = tab;
                scrollToTop();
                rebuildWidgets();
                if (minecraft.getLastInputType().isKeyboard()) setFocused(selectedTab);
            }).width(tabWidth).createNarration(text -> selected ? tr("current_tab", name).copy() : text.get()).build();
            category.active = !busy();
            tabs.addChild(category);
            if (selected) selectedTab = category;
        }
    }

    @Override void addFields() {
        timingWarning = null;
        if (needsRead || !Config.readable()) label(tr("read_failed"));
        for (ConfigField field : ConfigField.values()) {
            if (field.group == group) addField(field);
        }
        if (group == ConfigField.Group.GENERAL) {
            body.addChild(SpacerElement.height(4));
            LinearLayout pages = body.addChild(LinearLayout.horizontal().spacing(6));
            int w = (contentWidth - 6) / 2;
            Button world = button(pages, w, tr("automation"), () -> minecraft.gui.setScreen(new AutomationScreen(this)));
            world.active = !busy() && server != null && minecraft.player != null;
            if (server == null) world.setTooltip(Tooltip.create(tr("world_required")));
            button(pages, w, Component.translatable("minebackup.interop.title"),
                    () -> minecraft.gui.setScreen(new LinkStatusScreen(this, null))).active = !busy();
        }
        if (group == ConfigField.Group.ADVANCED) {
            timingWarning = body.addChild(new MultiLineTextWidget(warning(), font).setMaxWidth(contentWidth));
        }
    }

    private boolean hostContext() {
        return server != null || (minecraft.player == null && minecraft.getConnection() == null);
    }

    private boolean editable(ConfigField field) {
        if (field.hostOnly && !hostContext()) return false;
        return switch (field) {
            case FALLBACK, ATTEMPTS, HOST_WAIT -> Boolean.parseBoolean(draft.value(ConfigField.HOST));
            case DELAY, RETRY, LIMIT -> Boolean.parseBoolean(draft.value(ConfigField.CLIENT));
            default -> true;
        };
    }

    private static Component name(ConfigField field) { return tr("option." + field.key); }

    private static Component display(ConfigField field, String raw) {
        return field.choices.isEmpty() ? Component.literal(raw) : tr("value." + raw);
    }

    private void addField(ConfigField field) {
        Component hint = tr("hint." + field.key);
        if (!field.choices.isEmpty()) {
            Button button = Button.builder(display(field, draft.value(field)), b -> {
                int index = field.choices.indexOf(draft.value(field));
                draft.set(field, field.choices.get((index + 1) % field.choices.size()));
                if (field == ConfigField.HOST || field == ConfigField.CLIENT) {
                    // A disabled child keeps its last saved preference.
                    for (ConfigField child : draft.changed()) {
                        if (!editable(child)) draft.set(child, draft.baseValue(child));
                    }
                    rebuildWidgets();
                } else {
                    b.setMessage(display(field, draft.value(field)));
                    updateSave();
                }
            }).width(valueWidth()).createNarration(text -> tr("pair", name(field), text.get()).copy()).build();
            button.active = !busy() && editable(field);
            button.setTooltip(Tooltip.create(hint));
            option(name(field), button);
            return;
        }
        Component title = tr("range", name(field), field.min, field.max);
        EditBox box = new EditBox(font, valueWidth(), 20, title);
        box.setValue(draft.value(field));
        box.active = !busy() && editable(field);
        box.setEditable(box.active);
        option(title, box);
        box.setTextColor(field.normalize(box.getValue()) == null ? 0xffff7777 : 0xffeeeeee);
        box.setTooltip(Tooltip.create(hint));
        box.setResponder(raw -> {
            draft.set(field, raw);
            box.setTextColor(field.normalize(raw) == null ? 0xffff7777 : 0xffeeeeee);
            if (timingWarning != null) {
                timingWarning.setMessage(warning());
                arrangeBody();
            }
            updateSave();
        });
    }

    private Component warning() {
        String delay = ConfigField.DELAY.normalize(draft.value(ConfigField.DELAY));
        String limit = ConfigField.LIMIT.normalize(draft.value(ConfigField.LIMIT));
        if (Boolean.parseBoolean(draft.value(ConfigField.CLIENT)) && delay != null && limit != null
                && !Config.ClientReconnect.allowsFirstAttempt(Integer.parseInt(delay), Integer.parseInt(limit))) {
            return tr("timing_warning");
        }
        return Component.empty();
    }

    @Override boolean dirty() { return !draft.changed().isEmpty(); }

    @Override boolean canSave() {
        return !needsRead && Config.readable() && draft.changed().stream()
                .allMatch(f -> editable(f) && f.normalize(draft.value(f)) != null);
    }

    @Override void defaults() {
        for (ConfigField field : ConfigField.values()) {
            if (field.group == group && editable(field)) draft.reset(field);
        }
        rebuildWidgets();
    }

    @Override void save() {
        if (!current() || busy() || !canSave()) return;
        if (server != null && draft.changed().stream().anyMatch(field -> field.hostOnly)) {
            onServer(player -> {
                var owner = server.getSingleplayerProfile();
                boolean isOwner = owner != null && owner.id().equals(player.getUUID());
                return Config.commit(draft, isOwner);
            }, this::saved);
        } else {
            saved(Config.commit(draft, hostContext()));
        }
    }

    private void saved(Config.EditResult result) {
        if (result.status() == Config.EditStatus.SAVED || result.status() == Config.EditStatus.NO_CHANGES) {
            minecraft.gui.setScreen(parent);
            return;
        }
        notice = tr(result.status().name().toLowerCase(Locale.ROOT));
        if (result.field() != null) notice = tr("pair", name(result.field()), notice);
        rebuildWidgets();
    }

    @Override void refresh() {
        if (!current() || busy()) return;
        if (!Config.recoverForEditing()) {
            needsRead = true;
            notice = tr("read_failed");
            rebuildWidgets();
            return;
        }
        Config.Snapshot latest = Config.get();
        review(latest, new ConfigDraft(latest), draft.changed().iterator());
    }

    private void review(Config.Snapshot latest, ConfigDraft disk, Iterator<ConfigField> fields) {
        while (fields.hasNext()) {
            ConfigField field = fields.next();
            String currentValue = disk.value(field);
            if (currentValue.equals(draft.baseValue(field)) || currentValue.equals(field.normalize(draft.value(field)))) continue;
            minecraft.gui.setScreen(new ConfirmScreen(keep -> {
                if (!current()) { minecraft.gui.setScreen(null); return; }
                if (!keep) draft.set(field, currentValue);
                review(latest, disk, fields);
            }, name(field), tr("compare", display(field, currentValue), display(field, draft.value(field))),
                    tr("keep_mine"), tr("use_current")));
            return;
        }
        draft.rebase(latest);
        needsRead = false;
        notice = tr("refreshed");
        if (minecraft.gui.screen() != this) minecraft.gui.setScreen(this);
        else rebuildWidgets();
    }
}
