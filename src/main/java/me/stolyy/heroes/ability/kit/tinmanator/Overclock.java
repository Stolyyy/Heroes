package me.stolyy.heroes.ability.kit.tinmanator;

import me.stolyy.heroes.ability.template.ActiveAbility;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;

/**
 * Overclock (SMASH). He pushes his power cell past its limit for {@code active_duration}: he takes
 * {@code knockback_taken_mult} knockback and {@code damage_taken_mult} damage, and the bike burns
 * {@code fuel_mult} of its usual fuel. He runs hot the whole time - steam, sparks, and a warning beep that speeds up
 * near the end.
 *
 * <p>When it runs out (not if he dies first) the cell blows: {@code damage}/{@code knockback}/
 * {@code vertical_knockback} to enemies within {@code blast_radius}, and {@code self_damage} to him (never below 1
 * HP). No crater - it's all particles. Then he's sluggish: {@code after_speed_mult} speed for {@code after_time}.
 */
public class Overclock extends ActiveAbility {
    private static final Object KEY = new Object();
    private static final Particle.DustOptions HEAT = new Particle.DustOptions(Color.fromRGB(255, 60, 20), 1.1f);

    private final double knockbackTakenMult, damageTakenMult, selfDamage, blastRadius, verticalKnockback, afterSpeedMult;
    private final float fuelMult;
    private final int afterTicks, durationTicks;
    private final SoundEffect humSound, blastSound;

    private int activeTicks;
    private int sluggish = -1; // ticks left of the after-slow (-1 = none)

    public Overclock(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.knockbackTakenMult = Configs.requireDouble(this.config, "knockback_taken_mult");
        this.damageTakenMult = Configs.requireDouble(this.config, "damage_taken_mult");
        this.fuelMult = (float) Configs.requireDouble(this.config, "fuel_mult");
        this.selfDamage = Configs.requireDouble(this.config, "self_damage");
        this.blastRadius = Configs.requireDouble(this.config, "blast_radius");
        this.verticalKnockback = Configs.requireDouble(this.config, "vertical_knockback");
        this.afterSpeedMult = Configs.requireDouble(this.config, "after_speed_mult");
        this.afterTicks = (int) Math.round(Configs.requireDouble(this.config, "after_time") * 20);
        this.durationTicks = (int) Math.round(Configs.requireDouble(this.config, "active_duration") * 20);
        this.humSound = SoundEffect.optional(this.config, "visuals.hum_sound");
        this.blastSound = SoundEffect.optional(this.config, "visuals.blast_sound");
    }

    @Override
    protected void onActivate(Hero hero) {
        activeTicks = 0;
        endSlow(hero);
        hero.getAttributes().addKnockbackTakenMultiplier(KEY, knockbackTakenMult);
        hero.getAttributes().addDamageTakenMultiplier(KEY, damageTakenMult);
        hero.findAbility(Motorcycle.class).ifPresent(m -> m.setDrainMultiplier(fuelMult));
        Location at = hero.getController().getLocation().add(0, 1, 0);
        at.getWorld().spawnParticle(Particle.FLASH, at, 1, 0, 0, 0, 0, Color.fromRGB(255, 80, 30));
        at.getWorld().spawnParticle(Particle.ELECTRIC_SPARK, at, 30, 0.4, 0.6, 0.4, 0.3);
    }

    @Override
    protected void onActiveTick(Hero hero) {
        activeTicks++;
        Controller c = hero.getController();
        if (c == null) return;
        Location body = c.getLocation().add(0, 1.1, 0);
        World w = body.getWorld();
        // running hot: steam off him, sparks, a red glow at the core
        if (activeTicks % 2 == 0) w.spawnParticle(Particle.CLOUD, body.clone().add(0, 0.6, 0), 1, 0.25, 0.3, 0.25, 0.02);
        if (activeTicks % 3 == 0) w.spawnParticle(Particle.ELECTRIC_SPARK, body, 2, 0.3, 0.5, 0.3, 0.1);
        w.spawnParticle(Particle.DUST, body, 1, 0.15, 0.2, 0.15, 0, HEAT);
        if (activeTicks % 20 == 0) humSound.play(c.getLocation());
        // the warning: beeps that come faster and higher in the last 2 seconds
        int left = durationTicks - activeTicks;
        if (left <= 40 && left > 0) {
            int every = left > 20 ? 8 : left > 10 ? 4 : 2;
            if (left % every == 0) w.playSound(c.getLocation(), org.bukkit.Sound.BLOCK_NOTE_BLOCK_PLING, 1.2f, 1.2f + (40 - left) * 0.02f);
            if (left % 2 == 0) w.spawnParticle(Particle.FLAME, body, 2, 0.25, 0.4, 0.25, 0.02);
        }
    }

    /** It ran out: the cell blows. */
    @Override
    protected void onActiveExpired(Hero hero) {
        Controller c = hero.getController();
        if (c == null || c.getEntity() == null) return;
        LivingEntity self = c.getEntity();
        Location center = c.getLocation().add(0, 1, 0);
        World w = center.getWorld();
        w.spawnParticle(Particle.EXPLOSION_EMITTER, center, 1, 0, 0, 0, 0);
        w.spawnParticle(Particle.FLAME, center, 60, 1.2, 0.8, 1.2, 0.14);
        w.spawnParticle(Particle.LARGE_SMOKE, center, 35, 1.2, 0.8, 1.2, 0.05);
        w.spawnParticle(Particle.ELECTRIC_SPARK, center, 40, 1.0, 0.8, 1.0, 0.4);
        blastSound.play(center);
        for (LivingEntity victim : Hitbox.sphere(center, blastRadius).exclude(self).excludeTeammates(self).get()) {
            hit(hero, victim).damage(damage).knockback(knockback).verticalKnockback(verticalKnockback)
                    .fromLocation(center).execute();
        }
        if (selfDamage > 0 && self.getHealth() > 1) self.setHealth(Math.max(1, self.getHealth() - selfDamage));
        // and he's sluggish after
        hero.getAttributes().addSpeedMultiplier(c, KEY, afterSpeedMult);
        sluggish = afterTicks;
    }

    @Override
    protected void onDeactivate(Hero hero) {
        hero.getAttributes().removeKnockbackTakenModifier(KEY);
        hero.getAttributes().removeDamageTakenModifier(KEY);
        hero.findAbility(Motorcycle.class).ifPresent(m -> m.setDrainMultiplier(1f));
    }

    @Override
    protected void onAlwaysTick(Hero hero) {
        if (sluggish > 0 && --sluggish == 0) endSlow(hero);
    }

    @Override
    protected void onActiveDeath(Hero hero) {
        endSlow(hero);
    }

    @Override
    protected void onActiveOwnerLost(Hero hero) {
        endSlow(hero);
    }

    private void endSlow(Hero hero) {
        sluggish = -1;
        if (hero.getController() != null) hero.getAttributes().removeSpeedModifier(hero.getController(), KEY);
    }
}
