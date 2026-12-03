package com.leafuke.minebackup.client.gui;

import com.leafuke.minebackup.config.Config;
import com.leafuke.minebackup.config.ConfigDraft;
import com.leafuke.minebackup.config.ConfigField;
import com.leafuke.minebackup.client.LinkStatusScreen;
import net.minecraft.util.Formatting;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.client.gui.widget.MultilineTextWidget;
import net.minecraft.client.gui.tooltip.Tooltip;
import net.minecraft.client.gui.widget.TextWidget;
import net.minecraft.client.gui.widget.DirectionalLayoutWidget;
import net.minecraft.client.gui.widget.EmptyWidget;
import net.minecraft.client.gui.screen.ConfirmScreen;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;

import java.util.Iterator;
import java.util.Locale;

public final class MineBackupConfigScreen extends EditorScreen {
    private final ConfigDraft draft = new ConfigDraft(Config.get());
    private ConfigField.Group group = ConfigField.Group.GENERAL;
    private boolean needsRead = !Config.readable();
    private MultilineTextWidget timingWarning;
    private ButtonWidget selectedTab;

    public MineBackupConfigScreen(Screen parent) { super(parent, "title"); }

    @Override protected void addHeader(DirectionalLayoutWidget header) {
        Text scope = tr(server != null ? "scope.host" : hostContext() ? "scope.instance" : "scope.client");
        header.add(new TextWidget(scope.copy().formatted(Formatting.GRAY), textRenderer));
        DirectionalLayoutWidget tabs = header.add(DirectionalLayoutWidget.horizontal().spacing(4));
        ConfigField.Group[] groups = ConfigField.Group.values();
        int tabWidth = (contentWidth - (groups.length - 1) * 4) / groups.length;
        for (ConfigField.Group tab : groups) {
            Text name = tr("group." + tab.name().toLowerCase(Locale.ROOT));
            boolean selected = tab == group;
            Text title = selected ? name.copy().formatted(Formatting.YELLOW, Formatting.UNDERLINE) : name;
            ButtonWidget category = ButtonWidget.builder(title, b -> {
                if (tab == group) return;
                group = tab;
                scrollToTop();
                clearAndInit();
                if (client.getNavigationType().isKeyboard()) setFocused(selectedTab);
            }).width(tabWidth).narrationSupplier(text -> selected ? tr("current_tab", name).copy() : text.get()).build();
            category.active = !busy();
            tabs.add(category);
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
            body.add(EmptyWidget.ofHeight(4));
            DirectionalLayoutWidget pages = body.add(DirectionalLayoutWidget.horizontal().spacing(6));
            int w = (contentWidth - 6) / 2;
            ButtonWidget world = button(pages, w, tr("automation"), () -> client.setScreen(new AutomationScreen(this)));
            world.active = !busy() && server != null && client.player != null;
            if (server == null) world.setTooltip(Tooltip.of(tr("world_required")));
            button(pages, w, Text.translatable("minebackup.interop.title"),
                    () -> client.setScreen(new LinkStatusScreen(this, null))).active = !busy();
        }
        if (group == ConfigField.Group.ADVANCED) {
            timingWarning = body.add(new MultilineTextWidget(warning(), textRenderer).setMaxWidth(contentWidth));
        }
    }

    private boolean hostContext() {
        return server != null || (client.player == null && client.getNetworkHandler() == null);
    }

    private boolean editable(ConfigField field) {
        if (field.hostOnly && !hostContext()) return false;
        return switch (field) {
            case FALLBACK, ATTEMPTS, HOST_WAIT -> Boolean.parseBoolean(draft.value(ConfigField.HOST));
            case DELAY, RETRY, LIMIT -> Boolean.parseBoolean(draft.value(ConfigField.CLIENT));
            default -> true;
        };
    }

    private static Text name(ConfigField field) { return tr("option." + field.key); }

    private static Text display(ConfigField field, String raw) {
        return field.choices.isEmpty() ? Text.literal(raw) : tr("value." + raw);
    }

    private void addField(ConfigField field) {
        Text hint = tr("hint." + field.key);
        if (!field.choices.isEmpty()) {
            ButtonWidget button = ButtonWidget.builder(display(field, draft.value(field)), b -> {
                int index = field.choices.indexOf(draft.value(field));
                draft.set(field, field.choices.get((index + 1) % field.choices.size()));
                if (field == ConfigField.HOST || field == ConfigField.CLIENT) {
                    // A disabled child keeps its last saved preference.
                    for (ConfigField child : draft.changed()) {
                        if (!editable(child)) draft.set(child, draft.baseValue(child));
                    }
                    clearAndInit();
                } else {
                    b.setMessage(display(field, draft.value(field)));
                    updateSave();
                }
            }).width(valueWidth()).narrationSupplier(text -> tr("pair", name(field), text.get()).copy()).build();
            button.active = !busy() && editable(field);
            button.setTooltip(Tooltip.of(hint));
            option(name(field), button);
            return;
        }
        Text title = tr("range", name(field), field.min, field.max);
        TextFieldWidget box = new TextFieldWidget(textRenderer, valueWidth(), 20, title);
        box.setText(draft.value(field));
        box.active = !busy() && editable(field);
        box.setEditable(box.active);
        option(title, box);
        box.setEditableColor(field.normalize(box.getText()) == null ? 0xffff7777 : 0xffeeeeee);
        box.setTooltip(Tooltip.of(hint));
        box.setChangedListener(raw -> {
            draft.set(field, raw);
            box.setEditableColor(field.normalize(raw) == null ? 0xffff7777 : 0xffeeeeee);
            if (timingWarning != null) {
                timingWarning.setMessage(warning());
                arrangeBody();
            }
            updateSave();
        });
    }

    private Text warning() {
        String delay = ConfigField.DELAY.normalize(draft.value(ConfigField.DELAY));
        String limit = ConfigField.LIMIT.normalize(draft.value(ConfigField.LIMIT));
        if (Boolean.parseBoolean(draft.value(ConfigField.CLIENT)) && delay != null && limit != null
                && !Config.ClientReconnect.allowsFirstAttempt(Integer.parseInt(delay), Integer.parseInt(limit))) {
            return tr("timing_warning");
        }
        return Text.empty();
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
        clearAndInit();
    }

    @Override void save() {
        if (!current() || busy() || !canSave()) return;
        if (server != null && draft.changed().stream().anyMatch(field -> field.hostOnly)) {
            onServer(player -> {
                var owner = server.getHostProfile();
                boolean isOwner = owner != null && owner.getId().equals(player.getUuid());
                return Config.commit(draft, isOwner);
            }, this::saved);
        } else {
            saved(Config.commit(draft, hostContext()));
        }
    }

    private void saved(Config.EditResult result) {
        if (result.status() == Config.EditStatus.SAVED || result.status() == Config.EditStatus.NO_CHANGES) {
            client.setScreen(parent);
            return;
        }
        notice = tr(result.status().name().toLowerCase(Locale.ROOT));
        if (result.field() != null) notice = tr("pair", name(result.field()), notice);
        clearAndInit();
    }

    @Override void refresh() {
        if (!current() || busy()) return;
        if (!Config.recoverForEditing()) {
            needsRead = true;
            notice = tr("read_failed");
            clearAndInit();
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
            client.setScreen(new ConfirmScreen(keep -> {
                if (!current()) { client.setScreen(null); return; }
                if (!keep) draft.set(field, currentValue);
                review(latest, disk, fields);
            }, name(field), tr("compare", display(field, currentValue), display(field, draft.value(field))),
                    tr("keep_mine"), tr("use_current")));
            return;
        }
        draft.rebase(latest);
        needsRead = false;
        notice = tr("refreshed");
        if (client.currentScreen != this) client.setScreen(this);
        else clearAndInit();
    }
}
