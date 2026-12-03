package com.leafuke.minebackup.client.gui;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.MultiLineTextWidget;
import net.minecraft.client.gui.components.Renderable;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.client.gui.components.events.AbstractContainerEventHandler;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.narration.NarratableEntry;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/** Common margins and scroll viewport for settings, automation and link diagnostics. */
public abstract class SettingsPage extends Screen {
    protected int contentWidth;
    protected SettingsLayout body;
    private Viewport viewport;
    private int contentTop;
    private int footerTop;

    protected SettingsPage(Component title) {
        super(title);
    }

    protected void addHeader(SettingsLayout header) {}
    protected abstract void addBody();
    protected abstract void addFooter(SettingsLayout footer);

    @Override protected final void init() {
        int offset = viewport == null ? 0 : viewport.offset;
        contentWidth = Math.min(324, width - 36);
        SettingsLayout header = SettingsLayout.vertical(5);
        header.defaultCellSetting().alignHorizontallyCenter();
        header.addChild(new StringWidget(title, font));
        addHeader(header);
        header.arrangeElements();
        header.setX((width - header.getWidth()) / 2);
        header.setY(9);
        header.visitWidgets(this::addRenderableWidget);

        contentTop = header.getY() + header.getHeight() + 6;
        footerTop = height - 34;
        body = SettingsLayout.vertical(6);
        addBody();
        viewport = addRenderableWidget(new Viewport((width - contentWidth) / 2,
                contentTop + 6, Math.max(1, footerTop - contentTop - 12)));
        body.visitWidgets(viewport.widgets::add);
        body.setX(viewport.left);
        arrangeBody();
        viewport.scroll(offset);

        SettingsLayout footer = SettingsLayout.horizontal(4);
        addFooter(footer);
        footer.arrangeElements();
        footer.setX((width - footer.getWidth()) / 2);
        footer.setY(footerTop + 7);
        footer.visitWidgets(this::addRenderableWidget);
    }

    protected final void arrangeBody() {
        body.arrangeElements();
        viewport.scroll(viewport.offset);
    }

    protected final void scrollToTop() {
        if (viewport != null) viewport.scroll(0);
    }

    protected final void label(Component message) {
        body.addChild(new MultiLineTextWidget(message, font).setMaxWidth(contentWidth));
    }

    protected final Button button(SettingsLayout row, int width, Component text, Runnable press) {
        return row.addChild(Button.builder(text, b -> press.run()).width(width).build());
    }

    @Override public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        // This signature and the fill primitive are shared by the 1.20 render APIs.
        graphics.fill(0, 0, width, height, 0xd0101010);
        graphics.fill(0, contentTop, width, footerTop, 0x760c0c0c);
        graphics.fill(0, contentTop - 1, width, contentTop, 0x607f7f7f);
        graphics.fill(0, footerTop, width, footerTop + 1, 0x607f7f7f);
        super.render(graphics, mouseX, mouseY, partialTick);
    }

    private final class Viewport extends AbstractContainerEventHandler implements Renderable, NarratableEntry {
        private static final int SCROLLBAR_WIDTH = 6;
        private final int left;
        private final int top;
        private final int regionHeight;
        private final List<AbstractWidget> widgets = new ArrayList<>();
        private int offset;
        private boolean draggingScrollbar;

        Viewport(int left, int top, int regionHeight) {
            this.left = left;
            this.top = top;
            this.regionHeight = regionHeight;
        }

        @Override public List<? extends GuiEventListener> children() {
            return widgets;
        }

        @Override public ScreenRectangle getRectangle() {
            return new ScreenRectangle(left, top, contentWidth + SCROLLBAR_WIDTH, regionHeight);
        }

        @Override public boolean isMouseOver(double mouseX, double mouseY) {
            return mouseX >= left && mouseX < left + contentWidth + SCROLLBAR_WIDTH
                    && mouseY >= top && mouseY < top + regionHeight;
        }

        @Override public boolean mouseClicked(double x, double y, int button) {
            if (!isMouseOver(x, y)) return false;
            if (button == 0 && x >= left + contentWidth && maxOffset() > 0) {
                draggingScrollbar = true;
                setDragging(true);
                scrollToPointer(y);
                return true;
            }
            return super.mouseClicked(x, y, button);
        }

        @Override public boolean mouseDragged(double x, double y, int button, double dx, double dy) {
            if (!draggingScrollbar) return super.mouseDragged(x, y, button, dx, dy);
            scrollToPointer(y);
            return true;
        }

        @Override public boolean mouseReleased(double x, double y, int button) {
            if (!draggingScrollbar) return super.mouseReleased(x, y, button);
            draggingScrollbar = false;
            setDragging(false);
            return true;
        }

        public boolean mouseScrolled(double x, double y, double vertical) {
            if (!isMouseOver(x, y) || maxOffset() == 0 || vertical == 0.0) return false;
            scroll(offset - (int) Math.round(vertical * 24));
            return true;
        }

        public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
            return mouseScrolled(x, y, vertical);
        }

        // The 1.20.2+ wheel signature is absent from the minimum ForgeGradle mappings.
        public boolean m_6050_(double x, double y, double horizontal, double vertical) {
            return mouseScrolled(x, y, vertical);
        }

        @Override public void setFocused(GuiEventListener listener) {
            super.setFocused(listener);
            if (listener instanceof AbstractWidget widget) {
                int relativeY = widget.getY() - top;
                if (relativeY < 0) {
                    scroll(offset + relativeY);
                } else if (relativeY + widget.getHeight() > regionHeight) {
                    scroll(offset + relativeY + widget.getHeight() - regionHeight);
                }
            }
        }

        private int maxOffset() {
            return Math.max(0, body.getHeight() - regionHeight);
        }

        private int thumbHeight() {
            return Math.min(regionHeight, Math.max(6,
                    regionHeight * regionHeight / Math.max(1, body.getHeight())));
        }

        private void scroll(int target) {
            offset = Math.max(0, Math.min(maxOffset(), target));
            body.setY(top - offset);
        }

        private void scrollToPointer(double y) {
            int thumb = thumbHeight();
            int travel = regionHeight - thumb;
            if (travel > 0) {
                scroll((int) Math.round((y - top - thumb / 2.0) * maxOffset() / travel));
            }
        }

        @Override public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
            boolean hover = isMouseOver(mouseX, mouseY);
            int right = left + contentWidth;
            graphics.enableScissor(left, top, right, top + regionHeight);
            for (AbstractWidget widget : widgets) {
                widget.render(graphics, hover ? mouseX : -1, hover ? mouseY : -1, partialTick);
            }
            graphics.disableScissor();
            if (maxOffset() > 0) {
                int thumb = thumbHeight();
                int y = top + (regionHeight - thumb) * offset / maxOffset();
                graphics.fill(right + 1, top, right + 6, top + regionHeight, 0xff161616);
                graphics.fill(right + 1, y, right + 6, y + thumb, 0xff8a8a8a);
            }
        }

        @Override public NarrationPriority narrationPriority() {
            if (getFocused() != null) return NarrationPriority.FOCUSED;
            return widgets.stream().anyMatch(AbstractWidget::isHovered)
                    ? NarrationPriority.HOVERED : NarrationPriority.NONE;
        }

        @Override public void updateNarration(NarrationElementOutput narration) {
            if (getFocused() instanceof AbstractWidget widget) {
                widget.updateNarration(narration);
            } else {
                widgets.stream().filter(AbstractWidget::isHovered).findFirst()
                        .ifPresent(widget -> widget.updateNarration(narration));
            }
        }
    }
}
