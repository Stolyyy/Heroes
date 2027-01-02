package me.stolyy.heroes.vfx.effect;

import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;

import java.util.Collection;
import java.util.OptionalDouble;

/**
 * Invocation parameters passed when playing a {@link VisualEffect}. {@code viewers} limits who sees
 * it ({@code null} shows everyone) and works for particles only; an item display throws.
 */
public record PlayContext(
        Location at,
        @Nullable Vector direction,
        @Nullable Location end,
        OptionalDouble radiusOverride,
        @Nullable String skinId,
        @Nullable Collection<Player> viewers
) {
    public static PlayContext at(Location at) {
        return at(at, null);
    }

    public static PlayContext at(Location at, @Nullable String skinId) {
        return new PlayContext(at, null, null, OptionalDouble.empty(), skinId, null);
    }

    public static PlayContext directional(Location at, @Nullable Vector direction, @Nullable String skinId) {
        return new PlayContext(at, direction, null, OptionalDouble.empty(), skinId, null);
    }

    public static PlayContext sized(Location at, @Nullable Vector direction, double radiusOverride, @Nullable String skinId) {
        OptionalDouble radius = radiusOverride >= 0 ? OptionalDouble.of(radiusOverride) : OptionalDouble.empty();
        return new PlayContext(at, direction, null, radius, skinId, null);
    }

    public static PlayContext line(Location start, Location end, @Nullable String skinId) {
        return new PlayContext(start, null, end, OptionalDouble.empty(), skinId, null);
    }

    /** The same invocation, shown only to {@code viewers}. */
    public PlayContext seenBy(Collection<Player> viewers) {
        return new PlayContext(at, direction, end, radiusOverride, skinId, viewers);
    }
}
