package com.sereneworldgen.client;

import com.sereneworldgen.config.SereneWorldgenConfig;
import com.sereneworldgen.util.SereneWorldgenRuntime;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import org.lwjgl.glfw.GLFW;

import java.util.Locale;

/**
 * World-preset customization screen opened via the "Customize" button on Create New World
 * when "Serene Sailing - Endless Ocean" is selected.
 */
public class EndlessOceanCustomizeScreen extends Screen {

    private final Screen parent;
    private double selectedFrequency;
    private double selectedSize;
    private FrequencySlider frequencySlider;
    private SizeSlider sizeSlider;

    public EndlessOceanCustomizeScreen(Screen parent) {
        super(Component.translatable("screen.sereneworldgen.customize.title"));
        this.parent = parent;
        this.selectedFrequency = SereneWorldgenConfig.getIslandFrequency();
        this.selectedSize = SereneWorldgenConfig.getIslandSize();
    }

    @Override
    protected void init() {
        int centerX = this.width / 2;
        int centerY = this.height / 2;

        this.frequencySlider = new FrequencySlider(centerX - 130, centerY - 30, 260, 20, this.selectedFrequency);
        this.addRenderableWidget(this.frequencySlider);

        this.sizeSlider = new SizeSlider(centerX - 130, centerY - 4, 260, 20, this.selectedSize);
        this.addRenderableWidget(this.sizeSlider);

        this.addRenderableWidget(Button.builder(
                        Component.translatable("screen.sereneworldgen.customize.reset"),
                        btn -> {
                            this.frequencySlider.setFrequency(SereneWorldgenRuntime.DEFAULT_FREQUENCY);
                            this.sizeSlider.setIslandSize(SereneWorldgenRuntime.DEFAULT_ISLAND_SIZE);
                        })
                .bounds(centerX - 100, centerY + 26, 200, 20)
                .build());

        this.addRenderableWidget(Button.builder(
                        CommonComponents.GUI_DONE,
                        btn -> {
                            SereneWorldgenConfig.setIslandFrequency(this.selectedFrequency);
                            SereneWorldgenConfig.setIslandSize(this.selectedSize);
                            this.onClose();
                        })
                .bounds(centerX - 155, this.height - 28, 150, 20)
                .build());

        this.addRenderableWidget(Button.builder(
                        CommonComponents.GUI_CANCEL,
                        btn -> this.onClose())
                .bounds(centerX + 5, this.height - 28, 150, 20)
                .build());
    }

    @Override
    public void render(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
        super.render(guiGraphics, mouseX, mouseY, partialTick);
        int centerX = this.width / 2;
        int centerY = this.height / 2;

        guiGraphics.drawCenteredString(this.font, this.title, centerX, 20, 0xFFFFFF);
        var subtitleLines = this.font.split(
                Component.translatable("screen.sereneworldgen.customize.subtitle"),
                Math.max(160, this.width - 40));
        int subY = centerY - 38 - subtitleLines.size() * 11;
        for (int i = 0; i < subtitleLines.size(); i++) {
            guiGraphics.drawCenteredString(this.font, subtitleLines.get(i), centerX, subY + i * 11, 0xA0A0A0);
        }
    }

    @Override
    public void onClose() {
        if (this.minecraft != null) {
            this.minecraft.setScreen(this.parent);
        }
    }

    private static Component sizeTierLabel(double size) {
        if (size <= 0.60) {
            return Component.translatable("screen.sereneworldgen.customize.size.tiny");
        }
        if (size <= 0.85) {
            return Component.translatable("screen.sereneworldgen.customize.size.small");
        }
        if (size < 1.15) {
            return Component.translatable("screen.sereneworldgen.customize.size.default");
        }
        if (size <= 1.85) {
            return Component.translatable("screen.sereneworldgen.customize.size.large");
        }
        if (size <= 2.75) {
            return Component.translatable("screen.sereneworldgen.customize.size.huge");
        }
        return Component.translatable("screen.sereneworldgen.customize.size.continents");
    }

    private final class FrequencySlider extends AbstractSliderButton {
        FrequencySlider(int x, int y, int width, int height, double initialValue) {
            super(x, y, width, height, Component.empty(), Mth.clamp(initialValue, 0.0, 1.0));
            this.updateMessage();
        }

        void setFrequency(double freq) {
            this.value = Mth.clamp(Math.round(freq * 100.0) / 100.0, 0.0, 1.0);
            this.applyValue();
            this.updateMessage();
        }

        @Override
        protected void updateMessage() {
            double snapped = Math.round(this.value * 100.0) / 100.0;
            int percent = (int) Math.round(snapped * 100.0);
            String decimal = String.format(Locale.ROOT, "%.2f", snapped);
            this.setMessage(Component.translatable("screen.sereneworldgen.customize.slider", percent, decimal));
        }

        @Override
        public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
            if (keyCode == GLFW.GLFW_KEY_LEFT) {
                this.setFrequency(EndlessOceanCustomizeScreen.this.selectedFrequency - 0.01);
                return true;
            }
            if (keyCode == GLFW.GLFW_KEY_RIGHT) {
                this.setFrequency(EndlessOceanCustomizeScreen.this.selectedFrequency + 0.01);
                return true;
            }
            return super.keyPressed(keyCode, scanCode, modifiers);
        }

        @Override
        protected void applyValue() {
            EndlessOceanCustomizeScreen.this.selectedFrequency = Math.round(this.value * 100.0) / 100.0;
        }
    }

    private final class SizeSlider extends AbstractSliderButton {
        private static final double MIN = SereneWorldgenRuntime.MIN_ISLAND_SIZE;
        private static final double MAX = SereneWorldgenRuntime.MAX_ISLAND_SIZE;
        private static final double SPAN = MAX - MIN;

        SizeSlider(int x, int y, int width, int height, double initialSize) {
            super(x, y, width, height, Component.empty(), toNormalized(initialSize));
            this.updateMessage();
        }

        private static double toNormalized(double size) {
            return Mth.clamp((size - MIN) / SPAN, 0.0, 1.0);
        }

        private static double snapSize(double rawSize) {
            double clamped = SereneWorldgenRuntime.clampIslandSize(rawSize);
            return Math.round(clamped * 20.0) / 20.0; // 0.05x steps
        }

        void setIslandSize(double size) {
            double snapped = snapSize(size);
            this.value = toNormalized(snapped);
            this.applyValue();
            this.updateMessage();
        }

        @Override
        protected void updateMessage() {
            double snapped = snapSize(MIN + this.value * SPAN);
            String formatted = String.format(Locale.ROOT, "%.2f", snapped);
            this.setMessage(Component.translatable(
                    "screen.sereneworldgen.customize.size_slider", formatted, sizeTierLabel(snapped)));
        }

        @Override
        public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
            if (keyCode == GLFW.GLFW_KEY_LEFT) {
                this.setIslandSize(EndlessOceanCustomizeScreen.this.selectedSize - 0.05);
                return true;
            }
            if (keyCode == GLFW.GLFW_KEY_RIGHT) {
                this.setIslandSize(EndlessOceanCustomizeScreen.this.selectedSize + 0.05);
                return true;
            }
            return super.keyPressed(keyCode, scanCode, modifiers);
        }

        @Override
        protected void applyValue() {
            EndlessOceanCustomizeScreen.this.selectedSize = snapSize(MIN + this.value * SPAN);
        }
    }
}
