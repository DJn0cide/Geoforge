package com.geoforge.mod.client.screen;

import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.network.chat.Component;

import java.util.function.DoubleConsumer;
import java.util.function.DoubleFunction;

/** Slider over [min,max] with a label formatter and change callback. */
final class Slider extends AbstractSliderButton {
    private final String label;
    private final double min, max;
    private final DoubleFunction<String> fmt;
    private final DoubleConsumer onChange;

    Slider(int x, int y, int w, String label, double min, double max, double value, DoubleFunction<String> fmt, DoubleConsumer onChange) {
        super(x, y, w, 20, Component.empty(), (value - min) / (max - min));
        this.label = label; this.min = min; this.max = max; this.fmt = fmt; this.onChange = onChange;
        updateMessage();
    }

    double real() { return min + (max - min) * value; }

    @Override protected void updateMessage() { setMessage(Component.literal(label + ": " + fmt.apply(real()))); }

    @Override protected void applyValue() { onChange.accept(real()); }
}
