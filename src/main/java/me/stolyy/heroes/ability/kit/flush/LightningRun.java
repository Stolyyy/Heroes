package me.stolyy.heroes.ability.kit.flush;

import me.stolyy.heroes.ability.template.ActiveAbility;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import org.bukkit.Color;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Lightning Run (SMASH) - Sanic's old ult. For {@code active_duration} he runs at {@code speed_mult} speed and
 * every {@code fire_interval} zaps a lightning bolt at the nearest enemy within {@code range} - but only ones within
 * {@code vertical_range} blocks above or below him, so going up or down a level gets you out of it. Each bolt flies
 * at {@code bolt_speed} and hits the first enemy it passes for {@code damage}/{@code knockback}.
 */
public class LightningRun extends ActiveAbility {
    private static final Object KEY = new Object();
    private static final Particle.DustOptions BOLT = new Particle.DustOptions(Color.fromRGB(255, 230, 80), 1.0f);
    private static final Particle.DustOptions CORE = new Particle.DustOptions(Color.fromRGB(255, 255, 220), 0.7f);

    private final double speedMult, range, verticalRange, boltSpeed, boltRadius, maxBoltRange;
    private final int fireInterval;
    private final SoundEffect zapSound, hitSound;
    private final List<Bolt> bolts = new ArrayList<>();
    private int activeTicks;

    public LightningRun(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.speedMult = Configs.requireDouble(this.config, "speed_mult");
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
        hero.getAttributes().addSpeedMultiplier(c, KEY, speedMult);
        Location at = c.getLocation().add(0, 1, 0);
        at.getWorld().spawnParticle(Particle.ELECTRIC_SPARK, at, 40, 0.4, 0.7, 0.4, 0.4);
        at.getWorld().spawnParticle(Particle.FLASH, at, 1, 0, 0, 0, 0, Color.fromRGB(255, 230, 80));
    }

    @Override
    protected void onActiveTick(Hero hero) {
        activeTicks++;
        Controller c = hero.getController();
        if (c == null || c.getEntity() == null) return;
        LivingEntity self = c.getEntity();
        Location body = self.getLocation().add(0, 1, 0);
        // crackling trail as he runs
        self.getWorld().spawnParticle(Particle.ELECTRIC_SPARK, body, 3, 0.3, 0.5, 0.3, 0.05);
        if (activeTicks % fireInterval != 0) return;
        LivingEntity target = null;
        double best = range * range;
        for (LivingEntity e : Hitbox.sphere(body, range).exclude(self).excludeTeammates(self).get()) {
            if (Math.abs(e.getLocation().getY() - self.getLocation().getY()) > verticalRange) continue; // up/down a level: safe
            double d = e.getLocation().distanceSquared(self.getLocation());
            if (d < best) {
                best = d;
                target = e;
            }
        }
        if (target == null) return;
        Location from = body.clone().add(0, 0.3, 0);
        Vector dir = target.getLocation().add(0, target.getHeight() * 0.5, 0).toVector().subtract(from.toVector()).normalize();
        bolts.add(new Bolt(hero, from, dir));
        zapSound.play(from);
    }

    @Override
    protected void onAlwaysTick(Hero hero) {
        if (bolts.isEmpty()) return;
        Iterator<Bolt> it = bolts.iterator();
        while (it.hasNext()) if (it.next().tick()) it.remove();
    }

    @Override
    protected void onDeactivate(Hero hero) {
        if (hero.getController() != null) hero.getAttributes().removeSpeedModifier(hero.getController(), KEY);
    }

    @Override
    public boolean isIndependent() {
        return !bolts.isEmpty();
    }

    /** A bolt: flies straight, zig-zagging lightning drawn along it, hits the first enemy it meets. */
    private final class Bolt {
        private final Hero owner;
        private final World world;
        private final Vector dir;
        private Location at;
        private double travelled;

        Bolt(Hero owner, Location from, Vector dir) {
            this.owner = owner;
            this.world = from.getWorld();
            this.at = from.clone();
            this.dir = dir;
        }

        boolean tick() {
            Controller c = owner.getController();
            LivingEntity self = c != null ? c.getEntity() : null;
            ThreadLocalRandom r = ThreadLocalRandom.current();
            Location prev = at.clone();
            var wall = world.rayTraceBlocks(at, dir, boltSpeed, FluidCollisionMode.NEVER, true);
            double step = wall != null ? wall.getHitPosition().distance(at.toVector()) : boltSpeed;
            at = at.clone().add(dir.clone().multiply(step));
            travelled += step;
            // jagged lightning between the two points
            Vector seg = at.toVector().subtract(prev.toVector());
            for (double s = 0; s <= 1; s += 0.2) {
                Location p = prev.clone().add(seg.clone().multiply(s)).add(r.nextGaussian() * 0.12, r.nextGaussian() * 0.12, r.nextGaussian() * 0.12);
                world.spawnParticle(Particle.DUST, p, 1, 0, 0, 0, 0, s == 0 ? CORE : BOLT);
            }
            world.spawnParticle(Particle.ELECTRIC_SPARK, at, 2, 0.05, 0.05, 0.05, 0.05);
            for (LivingEntity v : Hitbox.sphere(at, boltRadius).exclude(self).excludeTeammates(self).get()) {
                hit(owner, v).damage(damage).knockback(knockback).direction(dir).execute();
                world.spawnParticle(Particle.ELECTRIC_SPARK, v.getLocation().add(0, 1, 0), 15, 0.3, 0.5, 0.3, 0.3);
                hitSound.play(v.getLocation());
                return true;
            }
            return wall != null || travelled >= maxBoltRange;
        }
    }
}
