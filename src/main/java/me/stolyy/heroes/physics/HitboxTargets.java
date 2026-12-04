package me.stolyy.heroes.physics;

import org.bukkit.World;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.BoundingBox;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Registry of non-living world objects (such as destructible barrels or props) that attack
 * {@link Hitbox} sweeps can strike alongside living targets.
 */
public final class HitboxTargets {

    /** A world-space targetable object that reacts to incoming ability hitboxes. */
    public interface WorldTarget {
        /** Stable unique identifier used for hit-history deduplication. */
        UUID targetId();

        World world();

        BoundingBox boundingBox();

        /** False once destroyed or in a non-targetable state (e.g. mid-air). */
        boolean isTargetable();

        /** Called when an ability hitbox strikes this target; {@code damage} is what that hit deals to a player. */
        void onAbilityHit(LivingEntity caster, double damage);
    }

    private static final Set<WorldTarget> TARGETS = new LinkedHashSet<>();

    private HitboxTargets() {}

    public static void register(WorldTarget target) {
        TARGETS.add(Objects.requireNonNull(target, "target"));
    }

    public static void unregister(WorldTarget target) {
        TARGETS.remove(target);
    }

    public static boolean isEmpty() {
        return TARGETS.isEmpty();
    }

    /** Returns a mutation-safe snapshot of currently targetable objects in {@code world}. */
    public static List<WorldTarget> snapshotIn(World world) {
        if (TARGETS.isEmpty() || world == null) return List.of();
        List<WorldTarget> result = new ArrayList<>();
        for (WorldTarget target : TARGETS) {
            if (target.isTargetable() && world.equals(target.world())) {
                result.add(target);
            }
        }
        return result;
    }

    /** Clears all registered targets (plugin shutdown). */
    public static void clear() {
        TARGETS.clear();
    }
}
