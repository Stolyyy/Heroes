package me.stolyy.heroes.hero.mechanics;

import org.jetbrains.annotations.Nullable;

/**
 * How high the jumps / HP / passives readout sits, in GUI pixels above the action bar.
 *
 * <p>The action bar itself can't move, so a lift above 0 draws the readout in a pack font whose glyphs
 * are raised by that many pixels (font/hud_N.json, one per {@link #STEP}) and centres it on screen; the
 * primary bar stays where it is. 0 keeps it in line after the primary bar. Where the crosshair is depends
 * on the player's screen and GUI scale, so they pick the height themselves.
 */
public final class HudPosition {
    /**
     * Font glyphs are packed into 256x256 atlas pages and a taller one is silently dropped (drawn as a
     * box). The raised glyphs are 12px icons padded by MAX, so 12 + MAX must stay within 256.
     */
    public static final int MAX = 240;
    public static final int STEP = 10;
    /** Just under the crosshair at GUI scale 4 on 1080p, the most common setup. */
    public static final int DEFAULT = 50;

    private HudPosition() {}

    /** Snapped to a step and kept in range, so it always names a font the pack has. */
    public static int clamp(int lift) {
        int snapped = Math.round(lift / (float) STEP) * STEP;
        return Math.max(0, Math.min(MAX, snapped));
    }

    /** The four presets this setting replaced, so saved choices carry over. */
    public static int fromLegacy(@Nullable String preset) {
        if (preset == null) return DEFAULT;
        return switch (preset) {
            case "ACTION_BAR" -> 0;
            case "RAISED" -> 20;
            case "UNDER_CROSSHAIR" -> 40;
            case "HIGH" -> 60;
            default -> DEFAULT;
        };
    }
}
