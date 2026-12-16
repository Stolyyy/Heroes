package me.stolyy.heroes.hero.mechanics;

/** How the jumps HUD shows jumps: one icon per jump, or a single icon with the number left. */
public enum JumpDisplayStyle {
    ICONS,
    COUNT;

    public static final JumpDisplayStyle DEFAULT = ICONS;

    public JumpDisplayStyle next() {
        return values()[(ordinal() + 1) % values().length];
    }
}
