package com.geoforge.mod.client.screen;

import com.geoforge.mod.structure.StructureRarity;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * Structure rarity editor: spacing multiplier per structure category (on top of the world's Spacing setting).
 * Stored in config/geoforge/structures.json, which also lists every structure set for per-set overrides.
 * Changes apply to chunks generated afterwards.
 */
public final class StructuresScreen extends Screen {
    private final Screen parent;
    private final double globalSpacing;

    public StructuresScreen(Screen parent, double globalSpacing) {
        super(Component.literal("Structure rarity"));
        this.parent = parent;
        this.globalSpacing = globalSpacing;
        StructureRarity.load();
    }

    @Override
    protected void init() {
        int w = Math.min(320, width - 40), x = (width - w) / 2, y = 48;
        for (StructureRarity.Category c : StructureRarity.Category.values()) {
            addRenderableWidget(new Slider(x, y, w, c.label, 0.25, 8, StructureRarity.category(c),
                    v -> String.format("%.2fx spacing (%s as common as vanilla)", v * globalSpacing, rarity(v * globalSpacing)),
                    v -> StructureRarity.setCategory(c, v)));
            y += 24;
        }
        addRenderableWidget(Button.builder(Component.literal("Reset to defaults"), b -> {
            for (StructureRarity.Category c : StructureRarity.Category.values()) StructureRarity.setCategory(c, c.def);
            rebuildWidgets();
        }).bounds(x, y + 6, w / 2 - 2, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Done"), b -> onClose()).bounds(x + w / 2 + 2, y + 6, w / 2 - 2, 20).build());
    }

    private static String rarity(double spacing) {
        double f = 1 / (spacing * spacing);
        return f >= 1 ? String.format("%.1fx", f) : "1/" + Math.round(1 / f);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float delta) {
        super.render(g, mouseX, mouseY, delta);
        g.drawCenteredString(font, title, width / 2, 14, 0xFFFFFF);
        g.drawCenteredString(font, String.format("Multiplied by the world's Spacing setting (%.2fx). Per structure set: config/geoforge/structures.json",
                globalSpacing), width / 2, 28, 0xA0A0A0);
        int y = 48 + StructureRarity.Category.values().length * 24 + 32;
        g.drawCenteredString(font, "Applies to newly generated chunks. Open the world map (Sites: on) to preview where structures spawn.",
                width / 2, y, 0xA0A0A0);
    }

    @Override
    public void onClose() {
        StructureRarity.save();
        minecraft.setScreen(parent);
    }
}
