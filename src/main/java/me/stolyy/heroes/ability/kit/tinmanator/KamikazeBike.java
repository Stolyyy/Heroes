package me.stolyy.heroes.ability.kit.tinmanator;

import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.game.Game;
import me.stolyy.heroes.game.GameManager;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.AbstractDisplayBuilder;
import me.stolyy.heroes.vfx.effect.DisplayTags;
import me.stolyy.heroes.vfx.effect.ItemDisplayBuilder;
import me.stolyy.heroes.vfx.effect.ParticleBuilder;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;

/**
 * Kamikaze Bike (passive on F/SWAP). While riding the motorcycle, hops Tinmanator off and sends
 * the riderless bike surging forward until it strikes an enemy, hits a wall, or {@code max_time}
 * elapses, detonating in a wall-checked blast. Consumes all energy.
 */
public class KamikazeBike extends BaseAbility {
    private static final ParticleBuilder TRAIL_FLAME = ParticleBuilder.of(Particle.FLAME)
            .count(2).offset(0.1, 0.1, 0.1).extra(0.01);
    private static final ParticleBuilder TRAIL_SMOKE = ParticleBuilder.of(Particle.LARGE_SMOKE)
            .count(1).offset(0.1, 0.1, 0.1).extra(0.01);
    private static final ParticleBuilder BLAST_EMITTER = ParticleBuilder.of(Particle.EXPLOSION_EMITTER).count(1);
    private static final ParticleBuilder BLAST_FLAME = ParticleBuilder.of(Particle.FLAME)
            .count(50).offset(1.2, 0.8, 1.2).extra(0.12);
    private static final ParticleBuilder BLAST_SMOKE = ParticleBuilder.of(Particle.LARGE_SMOKE)
            .count(30).offset(1.2, 0.8, 1.2).extra(0.05);

    protected final double speed;
    private final int maxTicks;
    private final double gravity;
    private final double blastRadius, verticalKnockback;
    private final double hopOff;
    private final SoundEffect launchSound, engineSound, blastSound;

    private final List<Runaway> bikes = new ArrayList<>();

    public KamikazeBike(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.speed = Configs.requireDouble(this.config, "speed");
        this.maxTicks = (int) Math.round(Configs.requireDouble(this.config, "max_time") * 20);
        this.gravity = Configs.requireDouble(this.config, "gravity");
        this.blastRadius = Configs.requireDouble(this.config, "blast_radius");
        this.verticalKnockback = Configs.requireDouble(this.config, "vertical_knockback");
        this.hopOff = Configs.requireDouble(this.config, "hop_off");
        this.launchSound = SoundEffect.optional(this.config, "visuals.launch_sound");
        this.engineSound = SoundEffect.optional(this.config, "visuals.engine_sound");
        this.blastSound = SoundEffect.optional(this.config, "visuals.blast_sound");
    }

    @Override
    public boolean isIndependent() {
        return true;
    }

    @Override
    protected boolean canUse(Hero hero) {
        Motorcycle moto = hero.findAbility(Motorcycle.class).orElse(null);
        if (moto != null && moto.isRiding() && moto.bikeLocation() != null) return true;
        hero.getController().sendActionBar(Component.text("Get on the bike first", NamedTextColor.RED));
        return false;
    }

    @Override
    public void perform(Hero hero) {
        Controller controller = hero.getController();
        Motorcycle moto = hero.requireAbility(Motorcycle.class);
        Location start = moto.bikeLocation();
        if (start == null) return;
        Vector dir = moto.heading();
        double startSpeed = Math.max(speed, moto.speed());
        moto.dismount(hero, false);
        controller.setVelocity(new Vector(0, hopOff, 0));
        hero.getEnergy().setEnergy(0);
        sendRunaway(hero, moto, start, dir, startSpeed);
    }

    protected final void sendRunaway(Hero hero, Motorcycle moto, Location start, Vector dir, double startSpeed) {
        ItemDisplay display = ItemDisplayBuilder.create(start)
                .tag(DisplayTags.VFX_DISPLAY)
                .modelData(moto.bikeModel(), hero.getSkin().getId())
                .scale(moto.bikeScale())
                .teleportDuration(1)
                .interpolationDuration(1)
                .spawn();
        AbstractDisplayBuilder.orient(display, moto.modelHeading(dir));
        bikes.add(new Runaway(display, start.toVector(), dir, startSpeed, moto));
        launchSound.play(start);
    }

    @Override
    protected void onTick(Hero hero) {
        if (bikes.isEmpty()) return;
        List<Runaway> finished = null;
        // Iterate a snapshot: a lethal blast can end the match and invoke onOwnerLost -> bikes.clear().
        for (Runaway bike : new ArrayList<>(bikes)) {
            if (bike.tick(hero)) {
                if (finished == null) finished = new ArrayList<>();
                finished.add(bike);
            }
        }
        if (finished != null) {
            bikes.removeAll(finished);
        }
    }

    @Override
    public void onOwnerLost(Hero hero) {
        super.onOwnerLost(hero);
        for (Runaway b : bikes) if (b.display.isValid()) b.display.remove();
        bikes.clear();
    }

    private final class Runaway {
        final ItemDisplay display;
        final World world;
        final Motorcycle moto;
        Vector pos;
        final Vector dir;
        final double speed;
        double vy;
        int age;

        Runaway(ItemDisplay display, Vector pos, Vector dir, double speed, Motorcycle moto) {
            this.display = display;
            this.world = display.getWorld();
            this.pos = pos;
            this.dir = dir;
            this.speed = speed;
            this.moto = moto;
        }

        /** Returns true once removed or detonated. */
        boolean tick(Hero hero) {
            age++;
            if (!display.isValid()) return true;
            Controller controller = hero.getController();
            LivingEntity self = controller != null ? controller.getEntity() : null;
            if (self == null) {
                display.remove();
                return true;
            }

            BikePhysics.Step step = BikePhysics.step(world, pos, dir, speed, vy, gravity, 0.45, 1.2);
            pos = step.pos();
            vy = step.vy();
            Location at = pos.toLocation(world);
            display.setInterpolationDelay(0);
            display.teleport(AbstractDisplayBuilder.canonical(at));
            AbstractDisplayBuilder.orient(display, moto.modelHeading(dir));
            TRAIL_FLAME.spawn(at.clone().subtract(dir.clone().multiply(1.0)).add(0, 0.4, 0));
            TRAIL_SMOKE.spawn(at.clone().subtract(dir.clone().multiply(1.2)).add(0, 0.5, 0));
            if (age % 6 == 0) engineSound.play(at);

            boolean outOfBounds = pos.getY() < world.getMinHeight()
                    || !PracticeManager.isWithinPracticeBounds(hero, at);
            if (!outOfBounds) {
                Game game = GameManager.getEntityGame(self);
                if (game != null && !game.settings().map().boundaries().contains(pos)) {
                    outOfBounds = true;
                }
            }
            if (outOfBounds) {
                display.remove();
                return true;
            }

            Location probeCenter = at.clone().add(0, 0.8, 0).add(dir.clone().multiply(0.6));
            boolean touched = PracticeManager.isWithinPracticeBounds(hero, probeCenter)
                    && !Hitbox.sphere(probeCenter, radius)
                            .exclude(self)
                            .excludeTeammates(self)
                            .filter(v -> PracticeManager.isWithinPracticeBounds(hero, v.getLocation()))
                            .checkWalls(true)
                            .get().isEmpty();
            if (!touched && !step.blocked() && age < maxTicks) return false;

            display.remove();
            Location center = at.clone().add(0, 0.8, 0);
            BLAST_EMITTER.spawn(center);
            BLAST_FLAME.spawn(center);
            BLAST_SMOKE.spawn(center);
            blastSound.play(center);
            if (PracticeManager.isWithinPracticeBounds(hero, center)) {
                for (LivingEntity victim : Hitbox.sphere(center, blastRadius)
                        .exclude(self)
                        .excludeTeammates(self)
                        .filter(v -> PracticeManager.isWithinPracticeBounds(hero, v.getLocation()))
                        .checkWalls(true)
                        .pierce(true)
                        .get()) {
                    hit(hero, victim).damage(damage).knockback(knockback).verticalKnockback(verticalKnockback)
                            .fromLocation(center).execute();
                }
            }
            return true;
        }
    }
}
