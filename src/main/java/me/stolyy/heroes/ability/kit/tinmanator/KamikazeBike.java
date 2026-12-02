package me.stolyy.heroes.ability.kit.tinmanator;

import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.AbstractDisplayBuilder;
import me.stolyy.heroes.vfx.effect.ItemDisplayBuilder;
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
 * Kamikaze Bike (a passive on a key - F). Only while he's riding: he hops off ({@code hop_off}) and the
 * bike carries on riderless at {@code speed} (or its own speed if that's faster). It drives on the ground
 * (curbs, ledges and all) until it runs into an enemy, a wall, or {@code max_time} runs out, then blows up:
 * {@code damage}/{@code knockback}/{@code vertical_knockback} within {@code blast_radius}.
 *
 * <p>The bike is gone with it: it costs all his energy, so he can't ride again until it refills to
 * the Motorcycle's start threshold.
 */
public class KamikazeBike extends BaseAbility {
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
        return true; // a bike already on its way still goes off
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
        // Straight out from under him: he hops off, the bike keeps going.
        Location start = moto.bikeLocation();
        if (start == null) return; // the bike went away between the check and now
        Vector dir = moto.heading();
        double startSpeed = Math.max(speed, moto.speed());
        moto.dismount(hero, false);
        controller.setVelocity(new Vector(0, hopOff, 0));
        hero.getEnergy().setEnergy(0); // the bike's gone: no riding until the tank refills
        sendRunaway(hero, moto, start, dir, startSpeed);
    }

    /** A riderless bike from {@code start} along {@code dir} that blows up on whatever it hits. */
    protected final void sendRunaway(Hero hero, Motorcycle moto, Location start, Vector dir, double startSpeed) {
        ItemDisplay display = ItemDisplayBuilder.create(start)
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
        bikes.removeIf(b -> b.tick(hero));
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

        /** Returns true once it's blown up. */
        boolean tick(Hero hero) {
            age++;
            if (!display.isValid()) return true;
            BikePhysics.Step step = BikePhysics.step(world, pos, dir, speed, vy, gravity, 0.45, 1.2);
            pos = step.pos();
            vy = step.vy();
            Location at = pos.toLocation(world);
            display.setInterpolationDelay(0);
            display.teleport(AbstractDisplayBuilder.canonical(at));
            AbstractDisplayBuilder.orient(display, moto.modelHeading(dir));
            world.spawnParticle(Particle.FLAME, at.clone().subtract(dir.clone().multiply(1.0)).add(0, 0.4, 0), 2, 0.1, 0.1, 0.1, 0.01);
            world.spawnParticle(Particle.LARGE_SMOKE, at.clone().subtract(dir.clone().multiply(1.2)).add(0, 0.5, 0), 1, 0.1, 0.1, 0.1, 0.01);
            if (age % 6 == 0) engineSound.play(at);

            LivingEntity self = hero.getController().getEntity();
            boolean touched = !Hitbox.sphere(at.clone().add(0, 0.8, 0).add(dir.clone().multiply(0.6)), radius)
                    .exclude(self).excludeTeammates(self).get().isEmpty();
            boolean fellOff = pos.getY() < hero.getController().getLocation().getY() - 40;
            if (!touched && !step.blocked() && age < maxTicks && !fellOff) return false;

            display.remove();
            if (fellOff) return true; // off the map - nothing to hit down there
            Location center = at.clone().add(0, 0.8, 0);
            world.spawnParticle(Particle.EXPLOSION_EMITTER, center, 1, 0, 0, 0, 0);
            world.spawnParticle(Particle.FLAME, center, 50, 1.2, 0.8, 1.2, 0.12);
            world.spawnParticle(Particle.LARGE_SMOKE, center, 30, 1.2, 0.8, 1.2, 0.05);
            blastSound.play(center);
            for (LivingEntity victim : Hitbox.sphere(center, blastRadius).exclude(self).excludeTeammates(self).get()) {
                hit(hero, victim).damage(damage).knockback(knockback).verticalKnockback(verticalKnockback)
                        .fromLocation(center).execute();
            }
            return true;
        }
    }
}
