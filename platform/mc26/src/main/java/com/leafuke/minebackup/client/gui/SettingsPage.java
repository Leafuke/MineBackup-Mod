package com.leafuke.minebackup.client.gui;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractScrollArea;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.MultiLineTextWidget;
import net.minecraft.client.gui.components.ScrollableLayout;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.client.gui.layouts.LinearLayout;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Common margins and scroll viewport for settings, automation and link diagnostics. */
public abstract class SettingsPage extends Screen {
    protected int contentWidth;
    protected LinearLayout body;
    private ScrollableLayout scroll;
    private AbstractScrollArea viewport;
    private int contentTop;
    private int footerTop;

    protected SettingsPage(Component title) { super(title); }

    protected void addHeader(LinearLayout header) {}
    protected abstract void addBody();
    protected abstract void addFooter(LinearLayout footer);

    @Override protected final void init() {
        double offset = viewport == null ? 0 : viewport.scrollAmount();
        contentWidth = Math.min(324, width - 36);
        LinearLayout header = LinearLayout.vertical().spacing(5);
        header.defaultCellSetting().alignHorizontallyCenter();
        header.addChild(new StringWidget(title, font));
        addHeader(header);
        header.arrangeElements();
        header.setX((width - header.getWidth()) / 2);
        header.setY(9);
        header.visitWidgets(this::addRenderableWidget);

        contentTop = header.getY() + header.getHeight() + 6;
        footerTop = height - 34;
        body = LinearLayout.vertical().spacing(6);
        addBody();
        scroll = new ScrollableLayout(minecraft, body, Math.max(1, footerTop - contentTop - 12));
        scroll.setMinWidth(contentWidth);
        arrangeBody();
        scroll.visitWidgets(widget -> {
            addRenderableWidget(widget);
            if (widget instanceof AbstractScrollArea area) {
                viewport = area;
                area.setScrollAmount(offset);
            }
        });

        LinearLayout footer = LinearLayout.horizontal().spacing(4);
        addFooter(footer);
        footer.arrangeElements();
        footer.setX((width - footer.getWidth()) / 2);
        footer.setY(footerTop + 7);
        footer.visitWidgets(this::addRenderableWidget);
    }

    protected final void arrangeBody() {
        scroll.arrangeElements();
        scroll.setX((width - scroll.getWidth()) / 2);
        scroll.setY(contentTop + 6);
    }

    protected final void scrollToTop() {
        if (viewport != null) viewport.setScrollAmount(0);
    }

    protected final void label(Component message) {
        body.addChild(new MultiLineTextWidget(message, font).setMaxWidth(contentWidth));
    }

    protected final Button button(LinearLayout row, int width, Component text, Runnable press) {
        return row.addChild(Button.builder(text, b -> press.run()).width(width).build());
    }

    @Override public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        super.extractBackground(graphics, mouseX, mouseY, partialTick);
        graphics.fill(0, contentTop, width, footerTop, 0x760c0c0c);
        graphics.fill(0, contentTop - 1, width, contentTop, 0x607f7f7f);
        graphics.fill(0, footerTop, width, footerTop + 1, 0x607f7f7f);
    }
}
