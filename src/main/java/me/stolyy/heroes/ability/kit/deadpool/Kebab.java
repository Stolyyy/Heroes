package me.stolyy.heroes.ability.kit.deadpool;

import me.stolyy.heroes.ability.kit.KitStatus;
import me.stolyy.heroes.ability.template.ActiveAbility;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.game.GameManager;
import me.stolyy.heroes.game.SpawnProtection;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.mechanics.StatusEffects;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.physics.Interactions;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * Deadpool Kebab (the ult with the katanas out). After a short {@code windup} he charges in a straight line
 * ({@code speed} blocks a tick, up to {@code max_distance}) with one katana out in front. Every enemy the blade
 * touches is skewered on it ({@code skewer_damage}) and carried along - up to {@code max_skewered} of them, stacked
 * down the blade. Hit a wall and the whole kebab is pinned to it for {@code pin_time} ({@code wall_damage} each);
 * run out of distance and they slide off the end, flung forward ({@code release_damage}, {@code release_knockback}).
 */
public class Kebab extends ActiveAbility implements DeadpoolUlt.Picked {
    private final double speed, maxDistance, bladeRadius, skewerDamage, wallDamage, releaseDamage, releaseKnockback, spacing;
    private final int maxSkewered, pinTicks;
    private final SoundEffect skewerSound, wallSound, chargeSound;
    private final Object pinKey = new Object();

    private final List<LivingEntity> skewered = new ArrayList<>();
    private @Nullable Vector dir;
    private double travelled;
    private boolean ended;
    private int windupAge;

    public Kebab(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.speed = Configs.requireDouble(this.config, "speed");
        this.maxDistance = Configs.requireDouble(this.config, "max_distance");
        this.bladeRadius = Configs.requireDouble(this.config, "blade_radius");
        this.skewerDamage = Configs.requireDouble(this.config, "skewer_damage");
        this.wallDamage = Configs.requireDouble(this.config, "wall_damage");
        this.releaseDamage = Configs.requireDouble(this.config, "release_damage");
        this.releaseKnockback = Configs.requireDouble(this.config, "release_knockback");
        this.spacing = Configs.requireDouble(this.config, "spacing");
        this.maxSkewered = Configs.requireInt(this.config, "max_skewered");
        this.pinTicks = Math.max(1, (int) Math.round(Configs.requireDouble(this.config, "pin_time") * 20));
        this.skewerSound = SoundEffect.optional(this.config, "visuals.skewer_sound");
        this.wallSound = SoundEffect.optional(this.config, "visuals.wall_sound");
        this.chargeSound = SoundEffect.optional(this.config, "visuals.charge_sound");
    }

    @Override
    public long ultLengthMs() {
        return windupMs + activeDuration;
    }

    @Override
    protected void onWindupStart(Hero hero) {
        windupAge = 0;
        Controller c = hero.getController();
        if (c == null) return;
        chargeSound.play(c.getLocation(), c);
        c.sendTitle(Component.text("KEBAB TIME", NamedTextColor.RED).decorate(TextDecoration.BOLD), Component.empty(), 2, 14, 4);
    }

    @Override
    protected void onAlwaysTick(Hero hero) {
        if (!isWindingUp()) return;
        Controller c = hero.getController();
        if (c == null || c.getEntity() == null) return;
        c.setVelocity(c.getVelocity().multiply(0.3)); // he plants his feet
        if (windupAge++ % 2 == 0) {
            Location front = c.getEyeLocation().add(c.getEyeLocation().getDirection().multiply(1.0)).add(0, -0.4, 0);
            front.getWorld().spawnParticle(Particle.ELECTRIC_SPARK, front, 3, 0.1, 0.1, 0.1, 0.02);
        }
    }

    @Override
    protected void onActivate(Hero hero) {
        Controller c = hero.getController();
        Vector look = c.getEyeLocation().getDirection();
        look.setY(look.getY() * 0.4); // mostly flat
        dir = look.lengthSquared() > 1.0E-6 ? look.normalize() : new Vector(1, 0, 0);
        travelled = 0;
        ended = false;
        skewered.clear();
        if (c.getEntity() != null) c.getEntity().swingMainHand();
    }

    private static Location chest(LivingEntity e) {
        return e.getLocation().add(0, e.getHeight() * 0.6, 0);
    }

    @Override
    protected void onActiveTick(Hero hero) {
        if (ended) return;
        Controller c = hero.getController();
        LivingEntity me = c != null ? c.getEntity() : null;
        if (me == null || dir == null) {
            deactivateNow(hero);
            return;
        }
        World w = me.getWorld();
        Location base = chest(me);
        Location tip = base.clone().add(dir.clone().multiply(1.2 + spacing * skewered.size()));

        // Pick up anyone the blade tip touches.
        if (skewered.size() < maxSkewered) {
            for (LivingEntity v : Hitbox.sphere(tip, bladeRadius + 0.6).exclude(me).excludeTeammates(me).get()) {
                if (skewered.size() >= maxSkewered) break;
                if (!v.isValid() || v.isDead() || skewered.contains(v)) continue;
                if (!GameManager.canTarget(me, v) || SpawnProtection.isProtected(v)) continue;
                skewered.add(v);
                hit(hero, v).damage(skewerDamage).knockback(0).execute();
                w.spawnParticle(Particle.DUST, chest(v), 18, 0.2, 0.3, 0.2, 0, BagOfTricks.BLOOD);
                skewerSound.play(chest(v), c);
            }
            tip = base.clone().add(dir.clone().multiply(1.2 + spacing * skewered.size()));
        }

        // Wall ahead of the tip: pin the lot.
        RayTraceResult wall = w.rayTraceBlocks(tip, dir, speed + 0.3, FluidCollisionMode.NEVER, true,
                b -> b.getType() != Material.BARRIER && b.getType() != Material.LIGHT);
        RayTraceResult selfWall = w.rayTraceBlocks(base, dir, speed + 0.6, FluidCollisionMode.NEVER, true,
                b -> b.getType() != Material.BARRIER && b.getType() != Material.LIGHT);
        if (wall != null || selfWall != null) {
            pinAll(hero, me, c);
            return;
        }
        if (travelled >= maxDistance) {
            releaseAll(hero);
            return;
        }

        // Charge, carrying the kebab.
        c.setVelocity(dir.clone().multiply(speed));
        me.setFallDistance(0);
        travelled += speed;
        for (int i = 0; i < skewered.size(); i++) {
            LivingEntity v = skewered.get(i);
            if (!v.isValid() || v.isDead()) continue;
            Location want = base.clone().add(dir.clone().multiply(1.2 + spacing * (i + 1)));
            Vector pull = want.toVector().subtract(chest(v).toVector());
            Interactions.applyVelocity(v, dir.clone().multiply(speed).add(pull.multiply(0.5)));
            v.setFallDistance(0);
        }
        w.spawnParticle(Particle.SWEEP_ATTACK, tip, 1, 0, 0, 0, 0);
        w.spawnParticle(Particle.CLOUD, me.getLocation().add(0, 0.2, 0), 2, 0.2, 0.05, 0.2, 0.01);
    }

    private void pinAll(Hero hero, LivingEntity me, Controller c) {
        ended = true;
        c.setVelocity(new Vector());
        World w = me.getWorld();
        for (LivingEntity v : skewered) {
            if (!v.isValid() || v.isDead()) continue;
            Interactions.applyVelocity(v, new Vector());
            StatusEffects.applyTo(v, KitStatus.timed("pin", pinTicks / 20.0), pinKey, hero, null);
            hit(hero, v).damage(wallDamage).knockback(0).execute();
            w.spawnParticle(Particle.DUST, chest(v), 24, 0.25, 0.35, 0.25, 0, BagOfTricks.BLOOD_DARK);
            w.spawnParticle(Particle.CRIT, chest(v), 14, 0.2, 0.3, 0.2, 0.3);
        }
        wallSound.play(me.getLocation(), c);
        if (!skewered.isEmpty()) {
            c.sendActionBar(Component.text(skewered.size() + "-PIECE KEBAB, PINNED!", NamedTextColor.RED).decorate(TextDecoration.BOLD));
        }
        skewered.clear();
        deactivateNow(hero);
    }

    private void releaseAll(Hero hero) {
        ended = true;
        for (LivingEntity v : skewered) {
            if (!v.isValid() || v.isDead() || dir == null) continue;
            hit(hero, v).damage(releaseDamage).knockback(releaseKnockback).verticalKnockback(0.6).direction(dir).execute();
        }
        skewered.clear();
        deactivateNow(hero);
    }

    @Override
    protected void onDeactivate(Hero hero) {
        if (!skewered.isEmpty()) releaseAll(hero);
        skewered.clear();
        dir = null;
    }
}
