package me.stolyy.heroes.ability.kit.flush;

import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.ability.template.ActiveAbility;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.ItemDisplayBuilder;
import me.stolyy.heroes.vfx.effect.ModelRef;
import me.stolyy.heroes.vfx.effect.ParticleBuilder;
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
 * Speed Force Barrage (SECONDARY). Sprints forward for up to {@code windup_time} at
 * {@code windup_speed} (starting the barrage immediately if an enemy enters the cone when
 * {@code start_in_range} is true), then throws {@code punches} punches spread evenly over
 * {@code barrage_duration} into a cone in front ({@code range} long, {@code cone_radius} wide at
 * the end), each dealing {@code damage}/{@code knockback} to everyone inside.
 *
 * <p>Started at <b>Speed Force II</b>, it cashes the Speed Force in: the same punches come over
 * {@code speed_force_duration} instead, and a finisher closes it — a big fist dealing
 * {@code finisher_damage}/{@code finisher_knockback} (+{@code finisher_vertical_knockback}) to
 * everyone in the cone, launching them the way Flush is facing.
 */
public class SpeedForceBarrage extends ActiveAbility {
    private static final Object RUN_KEY = new Object();
    private static final long ACTIVE_SAFETY_BUFFER_MS = 1000L;

    private static final ParticleBuilder RUN_DUST_GOLD = ParticleBuilder.of(Particle.DUST)
            .color(Color.fromRGB(255, 215, 40), 1.1f).count(4).offset(0.25, 0.45, 0.25);
    private static final ParticleBuilder RUN_DUST_RED = ParticleBuilder.of(Particle.DUST)
            .color(Color.fromRGB(230, 40, 30), 1.0f).count(2).offset(0.2, 0.4, 0.2);
    private static final ParticleBuilder RUN_SPARKS = ParticleBuilder.of(Particle.ELECTRIC_SPARK)
            .count(4).offset(0.3, 0.5, 0.3).extra(0.15);
    private static final ParticleBuilder PUNCH_SPARKS = ParticleBuilder.of(Particle.ELECTRIC_SPARK)
            .count(3).offset(0.1, 0.1, 0.1).extra(0.05);
    private static final ParticleBuilder FINISHER_VICTIM_SPARKS = ParticleBuilder.of(Particle.ELECTRIC_SPARK)
            .count(30).offset(0.4, 0.5, 0.4).extra(0.4);
    private static final ParticleBuilder FINISHER_VICTIM_DUST = ParticleBuilder.of(Particle.DUST)
            .color(Color.fromRGB(255, 215, 40), 1.1f).count(14).offset(0.3, 0.4, 0.3);
    private static final ParticleBuilder FINISHER_FIST_SPARKS = ParticleBuilder.of(Particle.ELECTRIC_SPARK)
            .count(20).offset(0.3, 0.3, 0.3).extra(0.3);
    private static final ParticleBuilder SONIC_BOOM = ParticleBuilder.of(Particle.SONIC_BOOM).count(1);

    private final int windupTicks;
    private final double windupSpeed;
    private final boolean startInRange;
    private final SoundEffect runSound;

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

    private final int speedForceIntervalTicks;
    private final double finisherDamage;
    private final double finisherKnockback;
    private final double finisherVertical;
    private final float finisherScale;
    private final SoundEffect finisherSound;
    private final long maxActiveMs;

    private int windupLeft;
    private int punchesLeft;
    private int timer;
    private boolean empowered;
    private int interval;
    private boolean mirror;

    public SpeedForceBarrage(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.windupTicks = (int) Math.round(Configs.requireDouble(this.config, "windup_time") * 20);
        this.windupSpeed = Configs.requireDouble(this.config, "windup_speed");
        this.startInRange = Configs.requireBoolean(this.config, "start_in_range");
        this.runSound = SoundEffect.optional(this.config, "visuals.run_sound");

        this.punches = Configs.requireInt(this.config, "punches");
        if (this.punches <= 0) {
            throw new IllegalArgumentException("SpeedForceBarrage punches must be > 0, got " + this.punches);
        }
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

        this.speedForceIntervalTicks = Math.max(1,
                (int) Math.round(Configs.requireDouble(this.config, "speed_force_duration") * 20 / punches));
        this.finisherDamage = Configs.requireDouble(this.config, "finisher_damage");
        this.finisherKnockback = Configs.requireDouble(this.config, "finisher_knockback");
        this.finisherVertical = Configs.requireDouble(this.config, "finisher_vertical_knockback");
        this.finisherScale = (float) Configs.requireDouble(this.config, "finisher_scale");
        this.finisherSound = SoundEffect.optional(this.config, "visuals.finisher_sound");

        int maxBarrageTicks = Math.max(punches * intervalTicks, (punches + 1) * speedForceIntervalTicks);
        this.maxActiveMs = (windupTicks + maxBarrageTicks) * Heroes.MS_PER_TICK + ACTIVE_SAFETY_BUFFER_MS;
    }

    @Override
    protected boolean canUse(Hero hero) {
        return !isActive();
    }

    @Override
    protected long activeDurationFor(Hero hero) {
        return maxActiveMs;
    }

    @Override
    protected void onActivate(Hero hero) {
        Controller controller = hero.getController();
        if (controller == null || controller.getEntity() == null) {
            deactivateNow(hero);
            return;
        }
        if (windupTicks > 0) {
            windupLeft = windupTicks;
            hero.getAttributes().addSpeedMultiplier(controller, RUN_KEY, windupSpeed);
            runSound.play(controller.getLocation(), controller);
            return;
        }
        startBarrage(hero);
    }

    private void startBarrage(Hero hero) {
        Controller controller = hero.getController();
        if (controller == null || controller.getEntity() == null) {
            deactivateNow(hero);
            return;
        }
        // At Speed Force II the barrage cashes it in its own way: faster, with a finisher on the end.
        empowered = hero.findAbility(Momentum.class).map(m -> m.consumeStage2(hero)).orElse(false);
        interval = empowered ? speedForceIntervalTicks : intervalTicks;
        punchesLeft = punches + (empowered ? 1 : 0);
        timer = 0;
        hero.getAttributes().addSpeedMultiplier(controller, this, selfSpeedMultiplier);
        if (empowered) {
            controller.sendActionBar(Component.text("SPEED FORCE BARRAGE", TextColor.color(0xFFD728))
                    .decorate(TextDecoration.BOLD));
            Afterimage.spawn(hero, 6, true);
            Afterimage.spawn(hero, 6, false);
        }
    }

    /** Run-in gap closer: lightning streak and afterimages until an enemy enters the cone or timer expires. */
    private void tickRun(Hero hero, Controller controller, LivingEntity self) {
        Location at = self.getLocation();
        RUN_DUST_GOLD.spawn(at.clone().add(0, 1.0, 0));
        RUN_DUST_RED.spawn(at.clone().add(0, 0.8, 0));
        if (windupLeft % 2 == 0) RUN_SPARKS.spawn(at.clone().add(0, 1.0, 0));
        if (windupLeft % 3 == 0) {
            mirror = !mirror;
            Afterimage.spawn(hero, 5, mirror);
        }
        boolean reached = false;
        if (startInRange) {
            Location eye = controller.getEyeLocation();
            Vector dir = eye.getDirection();
            if (dir.lengthSquared() > 1.0E-6) {
                reached = !Hitbox.cone(eye, dir.normalize(), coneRadius, range)
                        .exclude(self)
                        .excludeTeammates(self)
                        .checkWalls(true)
                        .filter(v -> PracticeManager.isWithinPracticeBounds(hero, v.getLocation()))
                        .get().isEmpty();
            }
        }
        if (--windupLeft <= 0 || reached) {
            windupLeft = 0;
            hero.getAttributes().removeSpeedModifier(controller, RUN_KEY);
            startBarrage(hero);
        }
    }

    @Override
    protected void onActiveTick(Hero hero) {
        Controller controller = hero.getController();
        LivingEntity self = controller != null ? controller.getEntity() : null;
        if (self == null || hero.isRespawning()) {
            deactivateNow(hero);
            return;
        }
        if (windupLeft > 0) {
            tickRun(hero, controller, self);
            return;
        }
        if (punchesLeft <= 0) {
            deactivateNow(hero);
            return;
        }
        if (--timer > 0) return;
        timer = interval;
        if (empowered && punchesLeft == 1) finisher(hero, controller, self);
        else punch(hero, controller, self);
        // A hit scoring the winning kill can tear the game down synchronously inside execute().
        if (!isActive()) return;
        if (--punchesLeft <= 0) {
            deactivateNow(hero);
        }
    }

    /** Speed Force II's last punch: one big fist that launches everyone in the cone. */
    private void finisher(Hero hero, Controller controller, LivingEntity self) {
        Location eye = controller.getEyeLocation();
        Vector dir = eye.getDirection().normalize();
        for (LivingEntity victim : Hitbox.cone(eye, dir, coneRadius, range)
                .exclude(self)
                .excludeTeammates(self)
                .checkWalls(true)
                .filter(v -> PracticeManager.isWithinPracticeBounds(hero, v.getLocation()))
                .get()) {
            hit(hero, victim).damage(finisherDamage).knockback(finisherKnockback)
                    .verticalKnockback(finisherVertical).direction(dir).execute();
            hitSound.play(victim.getEyeLocation(), controller);
            Location at = victim.getLocation().add(0, victim.getHeight() * 0.5, 0);
            FINISHER_VICTIM_SPARKS.spawn(at);
            FINISHER_VICTIM_DUST.spawn(at);
        }
        Location fist = eye.clone().add(dir.clone().multiply(2.0));
        ItemDisplayBuilder.create(fist)
                .modelData(punchModel, hero.getSkin().getId())
                .scale(finisherScale)
                .oriented(dir, 0)
                .lifetime(6)
                .spawn();
        SONIC_BOOM.spawn(eye.clone().add(dir.clone().multiply(2.5)));
        fist.getWorld().spawnParticle(Particle.FLASH, fist, 1, 0, 0, 0, 0, Color.WHITE);
        FINISHER_FIST_SPARKS.spawn(fist);
        controller.swingMainHand();
        finisherSound.play(eye, controller);
    }

    private void punch(Hero hero, Controller controller, LivingEntity self) {
        Location eye = controller.getEyeLocation();
        Vector dir = eye.getDirection().normalize();

        for (LivingEntity victim : Hitbox.cone(eye, dir, coneRadius, range)
                .exclude(self)
                .excludeTeammates(self)
                .checkWalls(true)
                .filter(v -> PracticeManager.isWithinPracticeBounds(hero, v.getLocation()))
                .get()) {
            hit(hero, victim).damage(damage).knockback(knockback).direction(dir).execute();
            hitSound.play(victim.getEyeLocation(), controller);
        }

        // Flash a fist at a random spot inside the cone.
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
        PUNCH_SPARKS.spawn(at);
        controller.swingMainHand();
        punchSound.play(eye, controller);
    }

    @Override
    protected void onDeactivate(Hero hero) {
        windupLeft = 0;
        punchesLeft = 0;
        timer = 0;
        empowered = false;
        if (hero.getController() != null) {
            hero.getAttributes().removeSpeedModifier(hero.getController(), RUN_KEY);
            hero.getAttributes().removeSpeedModifier(hero.getController(), this);
        }
    }

    @Override
    protected void onActiveOwnerLost(Hero hero) {
        Afterimage.clearFor(hero);
    }
}
