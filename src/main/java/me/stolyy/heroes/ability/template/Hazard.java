package me.stolyy.heroes.ability.template;

import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.ability.Ability;
import me.stolyy.heroes.game.PracticeArena;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.mechanics.StatusEffects;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.physics.Interactions;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.effect.ParticleBuilder;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * Reusable timed ground-hazard utility (like {@link Aoe} and {@link Planted}) configured from a
 * {@code hazard:} YAML section. Owns active area instances that pulse damage (and optional status)
 * on a per-victim interval while clamping visuals and hits to the caster's practice arena.
 */
public class Hazard {
    private static final int VISUAL_INTERVAL_TICKS = 5;

    private final Ability sourceAbility;
    private final double damage;
    private final double radius;
    private final int durationTicks;
    private final int hitIntervalTicks;
    private final ParticleBuilder areaParticle;
    private final double ringSpacing;
    private final int pointsPerBlock;
    private final double jitter;
    private final SoundEffect hitSound;
    private final @Nullable StatusEffects.Spec status;

    private final List<ActiveZone> zones = new ArrayList<>();

    public Hazard(ConfigurationSection section, Ability sourceAbility) {
        this.sourceAbility = sourceAbility;
        this.damage = Configs.requireDouble(section, "damage");
        this.radius = Configs.requireDouble(section, "radius");
        this.durationTicks = (int) (Configs.requireDouble(section, "duration") * Heroes.TICKS_PER_SECOND);
        this.hitIntervalTicks = Configs.requireInt(section, "hit_interval");

        ConfigurationSection visual = Configs.requireSection(section, "visuals.area_visual");
        this.areaParticle = ParticleBuilder.of(Particle.valueOf(Configs.requireString(visual, "particle").toUpperCase()));
        this.ringSpacing = Configs.requireDouble(section, "area_ring_spacing");
        this.pointsPerBlock = Configs.requireInt(section, "area_points_per_block");
        this.jitter = Configs.requireDouble(section, "area_jitter");
        this.hitSound = SoundEffect.optional(section, "visuals.hit_sound");
        this.status = section.contains("status") ? StatusEffects.Spec.fromConfig(section) : null;
    }

    /** Spawns a new active hazard zone at {@code center} if within the caster's practice bounds. */
    public void spawn(Hero owner, Location center) {
        if (!PracticeManager.isWithinPracticeBounds(owner, center)) return;
        zones.add(new ActiveZone(owner, center.clone(), durationTicks));
    }

    /** Advances all active zones by one tick; call from the owning ability's tick hook. */
    public void tick() {
        for (ActiveZone zone : new ArrayList<>(zones)) {
            if (zone.tick()) zones.remove(zone);
        }
    }

    /** Clears all active zones (and any status effects applied by this hazard). Call from {@code onOwnerLost}. */
    public void clear() {
        zones.clear();
        if (status != null) {
            StatusEffects.removeAllFrom(sourceAbility);
        }
    }

    private final class ActiveZone {
        private final Hero owner;
        private final Location center;
        private final @Nullable PracticeArena arena;
        private final Hitbox hitbox;
        private int ticksLeft;

        ActiveZone(Hero owner, Location center, int durationTicks) {
            this.owner = owner;
            this.center = center;
            this.arena = PracticeManager.practiceArenaOf(owner);
            this.ticksLeft = durationTicks;
            LivingEntity self = owner.getController().getEntity();
            this.hitbox = Hitbox.sphere(center, radius)
                    .exclude(self)
                    .excludeTeammates(self)
                    .filter(victim -> arena == null || arena.contains(victim.getLocation()))
                    .trackHits(hitIntervalTicks * Heroes.MS_PER_TICK)
                    .onHit(victim -> {
                        hitSound.play(victim.getEyeLocation(), owner.getController());
                        owner.triggerAbilityHit(sourceAbility, victim);
                        Interactions.InteractionBuilder interaction =
                                Interactions.on(owner.getController().getEntity(), victim)
                                        .abilityName(sourceAbility.getName())
                                        .damage(damage);
                        if (sourceAbility instanceof BaseAbility base) interaction.hurtTiltTicks(base.hurtTiltTicks());
                        boolean accepted = interaction.execute();
                        if (accepted && status != null) {
                            StatusEffects.applyTo(victim, status, sourceAbility, owner, null);
                        }
                    });
        }

        boolean tick() {
            if (--ticksLeft <= 0) return true;
            LivingEntity self = owner.getController() != null ? owner.getController().getEntity() : null;
            if (self == null) return true;

            if (ticksLeft % VISUAL_INTERVAL_TICKS == 0) {
                double visualRadius = arena != null
                        ? Math.min(radius, arena.maxRadiusInsideXZ(center))
                        : radius;
                if (visualRadius > 0) {
                    areaParticle.disc(center, visualRadius, ringSpacing, pointsPerBlock, jitter);
                }
            }
            hitbox.check();
            return false;
        }
    }
}
