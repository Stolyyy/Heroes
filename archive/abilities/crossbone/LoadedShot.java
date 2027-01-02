package me.stolyy.heroes.ability.kit.crossbone;

import org.jetbrains.annotations.Nullable;

/**
 * Authoritative Java representation of what is currently loaded into Crossbone's crossbow.
 * Stored in Java rather than trusted from {@code CrossbowMeta} so cosmetic refreshes and respawns
 * can re-apply the exact loaded state cleanly. A load holds no arrows: they leave the Quiver when the shot fires.
 */
public record LoadedShot(
        ShotKind kind,
        boolean fireworkVisual,
        @Nullable ArmedCrossbowShot source
) {
    /** An ordinary Barrage load. */
    static final LoadedShot BARRAGE = new LoadedShot(ShotKind.BARRAGE, false, null);

    static LoadedShot of(ArmedCrossbowShot armed) {
        return new LoadedShot(armed.shotKind(), armed.usesFireworkVisual(), armed);
    }
}
