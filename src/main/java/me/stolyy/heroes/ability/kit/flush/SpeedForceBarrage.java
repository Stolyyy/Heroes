package me.stolyy.heroes.ability.kit.flush;

import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.ItemDisplayBuilder;
import me.stolyy.heroes.vfx.effect.ModelRef;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.Vector;

import java.util.concurrent.ThreadLocalRandom;

/**
 * Speed Force Barrage (SECONDARY). Throws {@code punches} punches spread evenly over
 * {@code barrage_duration} into a cone in front ({@code range} long, {@code cone_radius} wide at
 * the end), each dealing {@code damage}/{@code knockback} to everyone inside. Every punch flashes
 * the fist model for {@code punch_display_ticks} at a random spot in front of The Flush.
 *
 * <p>Started at <b>Speed Force II</b>, it cashes the Speed Force in (instead of the usual next-hit bonus):
 * the same punches come over {@code speed_force_duration} instead, and a finisher closes it - a big fist
 * dealing {@code finisher_damage} / {@code finisher_knockback} (+{@code finisher_vertical_knockback}) to
 * everyone in the cone, launching them the way he's facing.
 */
public class SpeedForceBarrage extends BaseAbility {
    private final int punches;
    private final int intervalTicks;
    private final double range;
    private final double coneRadius;
    private final double selfSpeedMultiplier;
    private final float punchScale;
    private final int punchDisplayTicks;
    private final ModelRef punchModel;
    private final SoundEffect punchSound;
    private final SoundEffect hitSound;

    private int punchesLeft;
    private int timer;

    // Speed Force II: faster, plus a finisher.
    private final int speedForceIntervalTicks;
    private final double finisherDamage, finisherKnockback, finisherVertical;
    private final float finisherScale;
    private final SoundEffect finisherSound;
    private boolean empowered;
    private int interval;

    // Optional run-in (windup_time > 0): sprint at windup_speed first - a gap closer - and the barrage
    // starts the moment an enemy is in punching range in front, or when the run-in is up.
    private static final Object RUN_KEY = new Object();
    private static final Particle.DustOptions BOLT = new Particle.DustOptions(Color.fromRGB(255, 215, 40), 1.1f);
    private static final Particle.DustOptions BOLT_RED = new Particle.DustOptions(Color.fromRGB(230, 40, 30), 1.0f);
    private final int windupTicks;
    private final double windupSpeed;
    private final boolean startInRange;
    private final SoundEffect runSound;
    private int windupLeft;
    private boolean mirror;

    public SpeedForceBarrage(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.windupTicks = (int) Math.round(this.config.getDouble("windup_time", 0) * 20);
        this.windupSpeed = this.config.getDouble("windup_speed", 1.0);
        this.startInRange = this.config.getBoolean("start_in_range", true);
        this.runSound = SoundEffect.optional(this.config, "visuals.run_sound");
        this.punches = Configs.requireInt(this.config, "punches");
        double durationTicks = Configs.requireDouble(this.config, "barrage_duration") * 20;
        this.intervalTicks = Math.max(1, (int) Math.round(durationTicks / punches));
        this.range = Configs.requireDouble(this.config, "range");
        this.coneRadius = Configs.requireDouble(this.config, "cone_radius");
        this.selfSpeedMultiplier = Configs.requireDouble(this.config, "self_speed_multiplier");
        this.punchScale = (float) Configs.requireDouble(this.config, "punch_scale");
        this.punchDisplayTicks = Configs.requireInt(this.config, "punch_display_ticks");
        this.punchModel = ModelRef.parse(Configs.requireSection(this.config, "visuals.punch_model"));
        this.punchSound = SoundEffect.optional(this.config, "visuals.punch_sound");
        this.hitSound = SoundEffect.optional(this.config, "visuals.hit_sound");
        this.speedForceIntervalTicks = Math.max(1, (int) Math.round(Configs.requireDouble(this.config, "speed_force_duration") * 20 / punches));
        this.finisherDamage = Configs.requireDouble(this.config, "finisher_damage");
        this.finisherKnockback = Configs.requireDouble(this.config, "finisher_knockback");
        this.finisherVertical = Configs.requireDouble(this.config, "finisher_vertical_knockback");
        this.finisherScale = (float) Configs.requireDouble(this.config, "finisher_scale");
        this.finisherSound = SoundEffect.optional(this.config, "visuals.finisher_sound");
    }

    @Override
    protected boolean canUse(Hero hero) {
        return punchesLeft == 0 && windupLeft == 0;
    }

    @Override
    public void perform(Hero hero) {
        if (windupTicks > 0) {
            windupLeft = windupTicks;
            hero.getAttributes().addSpeedMultiplier(hero.getController(), RUN_KEY, windupSpeed);
            runSound.play(hero.getController().getLocation(), hero.getController());
            return;
        }
        startBarrage(hero);
    }

    private void startBarrage(Hero hero) {
        // At Speed Force II the barrage cashes it in its own way: faster, with a finisher on the end.
        empowered = hero.findAbility(Momentum.class).map(m -> m.consumeStage2(hero)).orElse(false);
        interval = empowered ? speedForceIntervalTicks : intervalTicks;
        punchesLeft = punches + (empowered ? 1 : 0);
        timer = 0;
        hero.getAttributes().addSpeedMultiplier(hero.getController(), this, selfSpeedMultiplier);
        if (empowered) {
            Controller c = hero.getController();
            c.sendActionBar(Component.text("SPEED FORCE BARRAGE", TextColor.color(0xFFD728)).decorate(TextDecoration.BOLD));
            Afterimage.spawn(hero, 6, true);
            Afterimage.spawn(hero, 6, false);
        }
    }

    /** The run-in: lightning streak and afterimages; the barrage starts on reaching someone, or when it's up. */
    private void tickRun(Hero hero) {
        Controller controller = hero.getController();
        LivingEntity self = controller != null ? controller.getEntity() : null;
        if (self == null || hero.isRespawning()) {
            endRun(hero);
            return;
        }
        Location at = self.getLocation();
        at.getWorld().spawnParticle(Particle.DUST, at.clone().add(0, 1.0, 0), 4, 0.25, 0.45, 0.25, 0, BOLT);
        at.getWorld().spawnParticle(Particle.DUST, at.clone().add(0, 0.8, 0), 2, 0.2, 0.4, 0.2, 0, BOLT_RED);
        if (windupLeft % 2 == 0) at.getWorld().spawnParticle(Particle.ELECTRIC_SPARK, at.clone().add(0, 1, 0), 4, 0.3, 0.5, 0.3, 0.15);
        if (windupLeft % 3 == 0) {
            mirror = !mirror;
            Afterimage.spawn(hero, 5, mirror);
        }
        boolean reached = false;
        if (startInRange) {
            Location eye = controller.getEyeLocation();
            reached = !Hitbox.cone(eye, eye.getDirection().normalize(), coneRadius, range)
                    .exclude(self).excludeTeammates(self).get().isEmpty();
        }
        if (--windupLeft <= 0 || reached) {
            endRun(hero);
            startBarrage(hero);
        }
    }

    private void endRun(Hero hero) {
        windupLeft = 0;
        if (hero.getController() != null) hero.getAttributes().removeSpeedModifier(hero.getController(), RUN_KEY);
    }

    @Override
    protected void onTick(Hero hero) {
        if (windupLeft > 0) {
            tickRun(hero);
            return;
        }
        if (punchesLeft == 0) return;
        if (--timer > 0) return;
        timer = interval;
        if (empowered && punchesLeft == 1) finisher(hero);
        else punch(hero);
        if (--punchesLeft == 0) {
            empowered = false;
            hero.getAttributes().removeSpeedModifier(hero.getController(), this);
        }
    }

    /** Speed Force II's last punch: one big fist that launches everyone in the cone. */
    private void finisher(Hero hero) {
        Controller controller = hero.getController();
        Location eye = controller.getEyeLocation();
        Vector dir = eye.getDirection().normalize();
        LivingEntity self = controller.getEntity();
        for (LivingEntity victim : Hitbox.cone(eye, dir, coneRadius, range)
                .exclude(self).excludeTeammates(self).get()) {
            hit(hero, victim).damage(finisherDamage).knockback(finisherKnockback)
                    .verticalKnockback(finisherVertical).direction(dir).execute();
            hitSound.play(victim.getEyeLocation(), controller);
            Location at = victim.getLocation().add(0, victim.getHeight() * 0.5, 0);
            at.getWorld().spawnParticle(Particle.ELECTRIC_SPARK, at, 30, 0.4, 0.5, 0.4, 0.4);
            at.getWorld().spawnParticle(Particle.DUST, at, 14, 0.3, 0.4, 0.3, 0, BOLT);
        }
        hero.findAbility(SpeedRemnant.class).ifPresent(r ->
                r.recordCone(eye, dir, coneRadius, range, finisherDamage, finisherKnockback, finisherVertical, true));
        Location fist = eye.clone().add(dir.clone().multiply(2.0));
        ItemDisplayBuilder.create(fist)
                .modelData(punchModel, hero.getSkin().getId())
                .scale(finisherScale)
                .oriented(dir, 0)
                .lifetime(6)
                .spawn();
        fist.getWorld().spawnParticle(Particle.SONIC_BOOM, eye.clone().add(dir.clone().multiply(2.5)), 1, 0, 0, 0, 0);
        fist.getWorld().spawnParticle(Particle.FLASH, fist, 1, 0, 0, 0, 0, Color.WHITE);
        fist.getWorld().spawnParticle(Particle.ELECTRIC_SPARK, fist, 20, 0.3, 0.3, 0.3, 0.3);
        controller.swingMainHand();
        finisherSound.play(eye, controller);
    }

    private void punch(Hero hero) {
        Controller controller = hero.getController();
        Location eye = controller.getEyeLocation();
        Vector dir = eye.getDirection().normalize();
        LivingEntity self = controller.getEntity();

        for (LivingEntity victim : Hitbox.cone(eye, dir, coneRadius, range)
                .exclude(self).excludeTeammates(self).get()) {
            hit(hero, victim).damage(damage).knockback(knockback).direction(dir).execute();
            hitSound.play(victim.getEyeLocation(), controller);
        }
        hero.findAbility(SpeedRemnant.class).ifPresent(r ->
                r.recordCone(eye, dir, coneRadius, range, damage, knockback, 0, false));

        // Flash a fist somewhere in the cone, briefly.
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        Vector side = new Vector(-dir.getZ(), 0, dir.getX());
        if (side.lengthSquared() < 1.0E-6) side = new Vector(1, 0, 0);
        side.normalize();
        Vector up = side.clone().crossProduct(dir).normalize();
        double ahead = 1.2 + rng.nextDouble() * Math.max(0.1, range - 2.0);
        double spread = coneRadius * (ahead / range) * 0.8;
        Location at = eye.clone().add(dir.clone().multiply(ahead))
                .add(side.multiply((rng.nextDouble() * 2 - 1) * spread))
                .add(up.multiply((rng.nextDouble() * 2 - 1) * spread * 0.6));
        ItemDisplayBuilder.create(at)
                .modelData(punchModel, hero.getSkin().getId())
                .scale(punchScale)
                .oriented(dir, 0)
                .lifetime(punchDisplayTicks)
                .spawn();
        at.getWorld().spawnParticle(Particle.ELECTRIC_SPARK, at, 3, 0.1, 0.1, 0.1, 0.05);
        controller.swingMainHand();
        punchSound.play(eye, controller);
    }

    @Override
    public void onDeath(Hero hero) {
        super.onDeath(hero);
        endRun(hero);
        empowered = false;
        if (punchesLeft > 0) {
            punchesLeft = 0;
            hero.getAttributes().removeSpeedModifier(hero.getController(), this);
        }
    }

    @Override
    public void onOwnerLost(Hero hero) {
        endRun(hero);
        punchesLeft = 0;
        empowered = false;
    }
}
