package me.stolyy.heroes.physics;

import org.bukkit.entity.LivingEntity;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Tells its owner whenever one entity takes damage through {@link Interactions}, whoever dealt it. Hits that
 * were blocked or reduced to nothing don't count. Keyed by entity rather than registered on the victim's
 * event bus, because practice dummies have no hero and so no bus. The owner must {@link #stop} it.
 */
public final class DamageWatch {
    private static final Map<UUID, List<DamageWatch>> active = new HashMap<>();

    private final UUID victimId;
    private final Runnable onDamaged;

    private DamageWatch(UUID victimId, Runnable onDamaged) {
        this.victimId = victimId;
        this.onDamaged = onDamaged;
    }

    /** Runs {@code onDamaged} right after each damaging hit on {@code victim}, a lethal one included. */
    public static DamageWatch start(LivingEntity victim, Runnable onDamaged) {
        DamageWatch watch = new DamageWatch(victim.getUniqueId(), onDamaged);
        active.computeIfAbsent(watch.victimId, id -> new ArrayList<>()).add(watch);
        return watch;
    }

    /** Safe to call more than once, and from inside a callback. */
    public void stop() {
        active.computeIfPresent(victimId, (id, watches) -> {
            watches.remove(this);
            return watches.isEmpty() ? null : watches;
        });
    }

    static void onDamageTaken(LivingEntity victim) {
        for (DamageWatch watch : List.copyOf(active.getOrDefault(victim.getUniqueId(), List.of()))) {
            watch.onDamaged.run();
        }
    }
}
