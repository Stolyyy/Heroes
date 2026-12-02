package me.stolyy.heroes.ability.kit.crossbone;

import org.jetbrains.annotations.Nullable;

/**
 * Authoritative Java representation of what is currently loaded into Crossbone's crossbow.
 * Stored in Java rather than trusted from {@code CrossbowMeta} so cosmetic refreshes and respawns
 * can re-apply the exact loaded state cleanly.
 */
public record LoadedShot(
        ShotKind kind,
        int shotCount,
        int committedArrows,
        boolean fireworkVisual,
        @Nullable ArmedCrossbowShot source
) {}
