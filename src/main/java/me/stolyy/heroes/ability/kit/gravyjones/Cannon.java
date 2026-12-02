package me.stolyy.heroes.ability.kit.gravyjones;

import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.AbstractDisplayBuilder;
import me.stolyy.heroes.vfx.effect.ItemDisplayBuilder;
import me.stolyy.heroes.vfx.effect.ModelRef;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;

/**
 * Cannon (PRIMARY). Fires a heavy cannonball ({@code speed}) with strong drop ({@code gravity}).
 * The first thing it reaches stops it: an enemy takes {@code damage}/{@code knockback}; a powder
 * keg (placed, or carried by a Powder Parrot) takes {@code keg_damage}; a block just stops it.
 */
public class Cannon extends BaseAbility {
    private final double speed;
    private final double gravity;
    private final int maxTicks;
    private final int kegDamage;
    private final double kegHitRadius;
    private final float ballScale;
    private final ModelRef ballModel;
    private final SoundEffect fireSound, hitSound, impactSound;

    private final List<Ball> balls = new ArrayList<>();
    private PowderKegs kegs;

    public Cannon(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.speed = Configs.requireDouble(this.config, "speed");
        this.gravity = Configs.requireDouble(this.config, "gravity");
        this.maxTicks = Configs.requireInt(this.config, "max_flight_ticks");
        this.kegDamage = Configs.requireInt(this.config, "keg_damage");
        this.kegHitRadius = Configs.requireDouble(this.config, "keg_hit_radius");
        this.ballScale = (float) Configs.requireDouble(this.config, "ball_scale");
        this.ballModel = ModelRef.parse(Configs.requireSection(this.config, "visuals.ball_model"));
        this.fireSound = SoundEffect.optional(this.config, "visuals.fire_sound");
        this.hitSound = SoundEffect.optional(this.config, "visuals.hit_sound");
        this.impactSound = SoundEffect.optional(this.config, "visuals.impact_sound");
    }

    private PowderKegs kegs(Hero hero) {
        if (kegs == null) kegs = hero.requireAbility(PowderKegs.class);
        return kegs;
    }

    @Override
    public void perform(Hero hero) {
        Controller controller = hero.getController();
        Location eye = controller.getEyeLocation();
        Vector dir = eye.getDirection().normalize();
        balls.add(new Ball(hero, eye.clone().add(dir.clone().multiply(0.9)), dir.multiply(speed)));
        fireSound.play(eye, controller);
        eye.getWorld().spawnParticle(Particle.LARGE_SMOKE, eye.clone().add(eye.getDirection().multiply(1.2)), 6, 0.15, 0.15, 0.15, 0.03);
    }

    @Override
    protected void onTick(Hero hero) {
        balls.removeIf(b -> b.tick(hero));
    }

    @Override
    public boolean isIndependent() {
        return true; // a fired cannonball finishes its flight
    }

    @Override
    public void onOwnerLost(Hero hero) {
        for (Ball b : balls) b.remove();
        balls.clear();
    }

    private final class Ball {
        private final World world;
        private Vector pos;
        private final Vector vel;
        private final ItemDisplay display;
        private int age;

        Ball(Hero hero, Location start, Vector velocity) {
            this.world = start.getWorld();
            this.pos = start.toVector();
            this.vel = velocity;
            this.display = ItemDisplayBuilder.create(start)
                    .modelData(ballModel, hero.getSkin().getId())
                    .scale(ballScale)
                    .smooth(1, 1)
                    .spawn();
        }

        /** Returns true when the ball is done. */
        boolean tick(Hero hero) {
            age++;
            vel.setY(vel.getY() - gravity);
            double len = vel.length();
            Vector dir = vel.clone().multiply(1.0 / len);

            // How far it gets this tick before a wall.
            RayTraceResult wall = world.rayTraceBlocks(pos.toLocation(world), dir, len, FluidCollisionMode.NEVER, true);
            double travel = wall != null ? wall.getHitPosition().distance(pos) : len;

            // Kegs first (sample the segment), then enemies, then the wall.
            for (double d = 0; d <= travel; d += 0.4) {
                Vector p = pos.clone().add(dir.clone().multiply(d));
                Keg keg = kegs(hero).kegNear(world, p, kegHitRadius);
                if (keg != null) {
                    kegs(hero).shootKeg(hero, keg, kegDamage, -1); // mid-air: its full blast
                    impact(p);
                    return true;
                }
            }
            LivingEntity self = hero.getController().getEntity();
            for (LivingEntity victim : Hitbox.box(pos.toLocation(world), dir, radius * 2, radius * 2, travel + radius)
                    .exclude(self).excludeTeammates(self).checkWalls(true).get()) {
                hit(hero, victim).damage(damage).knockback(knockback).direction(dir).execute();
                hitSound.play(victim.getEyeLocation(), hero.getController());
                impact(victim.getLocation().add(0, 1, 0).toVector());
                return true;
            }
            if (wall != null) {
                impact(wall.getHitPosition());
                return true;
            }

            pos.add(vel);
            if (display.isValid()) AbstractDisplayBuilder.follow(display, pos.toLocation(world), dir, 0);
            if (age % 2 == 0) world.spawnParticle(Particle.SMOKE, pos.toLocation(world), 2, 0.05, 0.05, 0.05, 0.01);
            if (age >= maxTicks) {
                remove();
                return true;
            }
            return false;
        }

        private void impact(Vector at) {
            Location l = at.toLocation(world);
            world.spawnParticle(Particle.EXPLOSION, l, 1, 0, 0, 0, 0);
            world.spawnParticle(Particle.LARGE_SMOKE, l, 6, 0.2, 0.2, 0.2, 0.02);
            impactSound.play(l);
            remove();
        }

        void remove() {
            if (display.isValid()) display.remove();
        }
    }
}
