package me.stolyy.heroes.npc;

import me.stolyy.heroes.vfx.effect.TextDisplayBuilder;
import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Display;
import org.bukkit.entity.TextDisplay;

/**
 * The stacked text lines above a lobby NPC, shared by the queue NPCs and the hero NPCs so both sit at the same
 * heights. Row 0 is the top line (the NPC's name); each further row is one {@link #SPACING} lower.
 *
 * <p>Each line is its own display at a fixed spot with no translation: a translated display that faces the camera
 * swings off its NPC as the viewer looks up or down, because the offset turns with the camera.
 */
public final class NpcTextLines {
    /** Height of row 0 above the NPC's feet. */
    private static final double TOP_HEIGHT = 2.9;
    private static final double SPACING = 0.3;
    private static final int DEFAULT_WIDTH = 200;

    private NpcTextLines() {}

    /** Spawns the line for {@code row} above an NPC standing at {@code feet}. */
    public static TextDisplay spawn(Location feet, int row, Component text, NamespacedKey tag) {
        return spawn(feet, row, text, tag, DEFAULT_WIDTH);
    }

    /** Like the other, but text wider than {@code width} pixels wraps. Extra lines stack upward from {@code row}. */
    public static TextDisplay spawn(Location feet, int row, Component text, NamespacedKey tag, int width) {
        return TextDisplayBuilder.create(feet.clone().add(0, TOP_HEIGHT - SPACING * row, 0))
                .text(text)
                .lineWidth(width)
                .billboard(Display.Billboard.CENTER)
                .transparentBackground()
                .tag(tag)
                .spawn();
    }
}
