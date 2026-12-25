package me.stolyy.heroes.vfx.ui;

import me.stolyy.heroes.ability.Cooldown;

/**
 * One hero passive on the jumps / HP readout (Action Bar Settings, "Passive Display").
 *
 * <p>{@code fill} is how charged it is, 0..1: the icon fills with colour from the bottom up and is fully
 * lit only at 1 (ready). {@code count}, when 0 or more, is drawn after the icon (Karakot's teleports in
 * the tank); -1 shows no number. {@code repeat} draws the icon that many times (Skullfire's jumps).
 * Abilities return one from {@code passiveHud}; most return null and show nothing.
 */
public record PassiveHud(Icon icon, float fill, int count, int repeat, boolean alwaysLit) {

    public PassiveHud(Icon icon, float fill, int count, int repeat) {
        this(icon, fill, count, repeat, false);
    }

    /**
     * Glyphs in the pack's hud fonts (font/hud.json, font/hud_N.json). Fill icons have rows + 1 glyphs
     * from {@code first}: stage k colours the bottom k pixel rows, the last stage is fully lit.
     */
    public enum Icon {
        TELEPORT('', 9, 10),
        OVERLOAD('', 10, 9),
        PARRY('', 9, 10),
        FLAME_DASH('', 10, 10),
        RTL('', 11, 10),
        POUNCE('', 11, 12),
        GRASP('', 10, 10),
        DEFECAKE('', 9, 11),
        SABER('', 10, 11),
        BULK_SLAM('', 9, 12),
        /** Skullfire: jumps still to gain before the jump cap. One glyph, always lit. */
        SKULL_JUMP('', 0, 10);

        final char first;
        /** Pixel rows of the icon; there are rows + 1 fill stages. 0 = a single glyph. */
        final int rows;
        final int advance;

        Icon(char first, int rows, int advance) {
            this.first = first;
            this.rows = rows;
            this.advance = advance;
        }

        /** Fully lit only when ready; otherwise the highest stage it has fully reached, never the lit one. */
        char glyph(float fill) {
            if (rows == 0) return first;
            int stage = fill >= 1f ? rows : Math.min(rows - 1, (int) (Math.max(0f, fill) * rows));
            return (char) (first + stage);
        }
    }

    /**
     * Icon always fully lit, with a number after it that carries the progress instead: gold once
     * ready, grey before (Marauder: his energy next to the saber).
     */
    public PassiveHud litWithCount(int count) {
        return new PassiveHud(icon, fill, count, repeat, true);
    }

    public static PassiveHud filling(Icon icon, float fill) {
        return new PassiveHud(icon, fill, -1, 1);
    }

    /**
     * From an ability's cooldown: fills with the cooldown timer and the energy still missing, together.
     * With {@code showCount}, it also shows how many uses the current energy covers (0 while the timer runs).
     */
    public static PassiveHud fromCooldown(Icon icon, Cooldown cooldown, float energy, boolean showCount) {
        // Energy is a float; the tiny epsilon stops 0.99999 regen from reading as one short.
        int whole = (int) Math.floor(energy + 1e-3f);
        int cost = cooldown.getEnergyCost();
        // getVisualProgress is how far from ready (1 = just used, 0 = ready). Fed unlimited energy it gives
        // the timer/charge part alone; the energy part is worked out here from the exact float, so a
        // 0..1 tank (Sgt) fills smoothly instead of jumping from empty to full.
        float timerLeft = cooldown.getVisualProgress(Integer.MAX_VALUE);
        float energyLeft = cost > 0 && energy < cost ? 1f - energy / cost : 0f;
        float fill = cooldown.isReady(whole) ? 1f : 1f - Math.max(timerLeft, energyLeft);
        int count = -1;
        if (showCount) {
            boolean timerDone = !cooldown.isInUse() && cooldown.getTimeRemaining() <= 0;
            count = !timerDone ? 0 : cost > 0 ? whole / cost : 1;
        }
        return new PassiveHud(icon, fill, count, 1);
    }
}
