package me.stolyy.heroes.ability.kit.flush;

import me.stolyy.heroes.ability.template.ActiveAbility;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.ParticleBuilder;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import org.bukkit.Color;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Lightning Run (SMASH). Runs at enhanced speed (via YAML {@code modifiers:}) for
 * {@code active_duration} and every {@code fire_interval} zaps a lightning bolt at the nearest
 * line-of-sight enemy within {@code range} and {@code vertical_range} blocks up or down. Each bolt
 * flies at {@code bolt_speed} with swept hit detection and strikes the first enemy it passes for
 * {@code damage}/{@code knockback}.
 */
public class LightningRun extends ActiveAbility {
    private static final Color FLASH_YELLOW = Color.fromRGB(255, 230, 80);
    private static final ParticleBuilder BOLT_DUST = ParticleBuilder.of(Particle.DUST)
            .color(FLASH_YELLOW, 1.0f).count(1);
    private static final ParticleBuilder CORE_DUST = ParticleBuilder.of(Particle.DUST)
            .color(Color.fromRGB(255, 255, 220), 0.7f).count(1);
    private static final ParticleBuilder ACTIVATE_SPARKS = ParticleBuilder.of(Particle.ELECTRIC_SPARK)
            .count(40).offset(0.4, 0.7, 0.4).extra(0.4);
    private static final ParticleBuilder RUN_SPARKS = ParticleBuilder.of(Particle.ELECTRIC_SPARK)
            .count(3).offset(0.3, 0.5, 0.3).extra(0.05);
    private static final ParticleBuilder BOLT_TIP_SPARKS = ParticleBuilder.of(Particle.ELECTRIC_SPARK)
            .count(2).offset(0.05, 0.05, 0.05).extra(0.05);
    private static final ParticleBuilder HIT_SPARKS = ParticleBuilder.of(Particle.ELECTRIC_SPARK)
            .count(15).offset(0.3, 0.5, 0.3).extra(0.3);

    private final double range;
    private final double verticalRange;
    private final double boltSpeed;
    private final double boltRadius;
    private final double maxBoltRange;
    private final int fireInterval;
    private final SoundEffect zapSound;
    private final SoundEffect hitSound;
    private final List<Bolt> bolts = new ArrayList<>();
    private int activeTicks;

    public LightningRun(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        rejectLegacyKey("speed_mult", "modifiers: [{target: SPEED, mult: ...}]");
        this.range = Configs.requireDouble(this.config, "range");
        this.verticalRange = Configs.requireDouble(this.config, "vertical_range");
        this.boltSpeed = Configs.requireDouble(this.config, "bolt_speed");
        this.boltRadius = Configs.requireDouble(this.config, "bolt_radius");
        this.maxBoltRange = Configs.requireDouble(this.config, "bolt_range");
        this.fireInterval = Math.max(1, (int) Math.round(Configs.requireDouble(this.config, "fire_interval") * 20));
        this.zapSound = SoundEffect.optional(this.config, "visuals.zap_sound");
        this.hitSound = SoundEffect.optional(this.config, "visuals.hit_sound");
    }

    @Override
    protected void onActivate(Hero hero) {
        activeTicks = 0;
        Controller c = hero.getController();
        if (c == null || c.getLocation() == null) return;
        Location at = c.getLocation().add(0, 1, 0);
        ACTIVATE_SPARKS.spawn(at);
        at.getWorld().spawnParticle(Particle.FLASH, at, 1, 0, 0, 0, 0, FLASH_YELLOW);
    }

    @Override
    protected void onActiveTick(Hero hero) {
        activeTicks++;
        Controller c = hero.getController();
        LivingEntity self = c != null ? c.getEntity() : null;
        if (self == null) return;
        Location body = self.getLocation().add(0, 1, 0);
        RUN_SPARKS.spawn(body);
        if (activeTicks % fireInterval != 0) return;

        LivingEntity target = null;
        double best = range * range;
        for (LivingEntity e : Hitbox.sphere(body, range)
                .exclude(self)
                .excludeTeammates(self)
                .checkWalls(true)
                .filter(v -> PracticeManager.isWithinPracticeBounds(hero, v.getLocation()))
                .get()) {
            if (Math.abs(e.getLocation().getY() - self.getLocation().getY()) > verticalRange) continue;
            double d = e.getLocation().distanceSquared(self.getLocation());
            if (d < best) {
                best = d;
                target = e;
            }
        }
        if (target == null) return;

        Location from = body.clone().add(0, 0.3, 0);
        Vector delta = target.getLocation().add(0, target.getHeight() * 0.5, 0)
                .toVector().subtract(from.toVector());
        if (delta.lengthSquared() < 1.0E-9) return;
        Vector dir = delta.normalize();
        double clampedRange = PracticeManager.clampPracticeRange(hero, from, dir, maxBoltRange);
        if (clampedRange <= 0) return;

        bolts.add(new Bolt(hero, from, dir, clampedRange));
        zapSound.play(from);
    }

    @Override
    protected void onAlwaysTick(Hero hero) {
        if (bolts.isEmpty()) return;
        // Iterate a snapshot: a bolt scoring the winning kill tears the game down synchronously
        // through onOwnerLost -> onActiveOwnerLost -> bolts.clear().
        for (Bolt bolt : new ArrayList<>(bolts)) {
            if (!bolts.contains(bolt)) continue;
            if (bolt.tick()) bolts.remove(bolt);
        }
    }

    @Override
    protected void onActiveOwnerLost(Hero hero) {
        bolts.clear();
    }

    @Override
    public boolean isIndependent() {
        if (bolts.isEmpty()) return false;
        for (Bolt bolt : bolts) {
            Controller c = bolt.owner.getController();
            if (c != null && c.getEntity() != null) return true;
        }
        return false;
    }

    /** Straight-flying lightning bolt with swept collision and jagged dust visuals. */
    private final class Bolt {
        private final Hero owner;
        private final World world;
        private final Vector dir;
        private final double boltRange;
        private Location at;
        private double travelled;

        Bolt(Hero owner, Location from, Vector dir, double boltRange) {
            this.owner = owner;
            this.world = from.getWorld();
            this.at = from.clone();
            this.dir = dir;
            this.boltRange = boltRange;
        }

        boolean tick() {
            Controller c = owner.getController();
            LivingEntity self = c != null ? c.getEntity() : null;
            if (self == null || !PracticeManager.isWithinPracticeBounds(owner, at)) return true;

            ThreadLocalRandom r = ThreadLocalRandom.current();
            Location prev = at.clone();
            double remaining = Math.min(boltSpeed, boltRange - travelled);
            RayTraceResult wall = remaining > 1.0E-6
                    ? world.rayTraceBlocks(at, dir, remaining, FluidCollisionMode.NEVER, true)
                    : null;
            double step = wall != null ? wall.getHitPosition().distance(at.toVector()) : remaining;
            at = at.clone().add(dir.clone().multiply(step));
            travelled += step;

            Vector seg = at.toVector().subtract(prev.toVector());
            for (double s = 0; s <= 1.0; s += 0.2) {
                Location p = prev.clone().add(seg.clone().multiply(s))
                        .add(r.nextGaussian() * 0.12, r.nextGaussian() * 0.12, r.nextGaussian() * 0.12);
                (s == 0 ? CORE_DUST : BOLT_DUST).spawn(p);
            }
            BOLT_TIP_SPARKS.spawn(at);

            double sweepLen = Math.max(step, 0.01);
            for (LivingEntity victim : Hitbox.box(prev, dir, boltRadius * 2, boltRadius * 2, sweepLen)
                    .exclude(self)
                    .excludeTeammates(self)
                    .checkWalls(true)
                    .pierce(false)
                    .filter(v -> PracticeManager.isWithinPracticeBounds(owner, v.getLocation()))
                    .get()) {
                hit(owner, victim).damage(damage).knockback(knockback).direction(dir).execute();
                HIT_SPARKS.spawn(victim.getLocation().add(0, 1, 0));
                hitSound.play(victim.getLocation());
                return true;
            }
            return wall != null || travelled >= boltRange - 1.0E-6;
        }
    }
}
