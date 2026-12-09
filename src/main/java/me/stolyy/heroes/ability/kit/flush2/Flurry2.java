package me.stolyy.heroes.ability.kit.flush2;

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
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.Vector;

import java.util.concurrent.ThreadLocalRandom;

/**
 * Flush 2's Secondary ({@code type: flurry2}): simplified, immediate rapid punch flurry with
 * flashing fist displays, trailing afterimages, and a knockback finisher punch on the final hit
 * (no Speed Force sprint-windup wrapper).
 */
public class Flurry2 extends ActiveAbility {
    private static final long ACTIVE_SAFETY_BUFFER_MS = 1000L;

    private static final ParticleBuilder PUNCH_SPARKS = ParticleBuilder.of(Particle.ELECTRIC_SPARK)
            .count(3).offset(0.1, 0.1, 0.1).extra(0.05);
    private static final ParticleBuilder FINISHER_VICTIM_SPARKS = ParticleBuilder.of(Particle.ELECTRIC_SPARK)
            .count(24).offset(0.35, 0.45, 0.35).extra(0.35);
    private static final ParticleBuilder FINISHER_VICTIM_DUST = ParticleBuilder.of(Particle.DUST)
            .color(Color.fromRGB(255, 215, 40), 1.1f).count(12).offset(0.3, 0.4, 0.3);
    private static final ParticleBuilder SONIC_BOOM = ParticleBuilder.of(Particle.SONIC_BOOM).count(1);

    private final int punches;
    private final int intervalTicks;
    private final double range;
    private final double coneRadius;
    private final double selfSpeedMultiplier;
    private final double stepImpulse;
    private final float punchScale;
    private final int punchDisplayTicks;
    private final ModelRef punchModel;
    private final SoundEffect punchSound;
    private final SoundEffect hitSound;
    private final double finisherDamage;
    private final double finisherKnockback;
    private final double finisherVertical;
    private final float finisherScale;
    private final SoundEffect finisherSound;
    private final long maxActiveMs;

    private int punchesLeft;
    private int timer;
    private int tickCount;
    private boolean mirror;

    public Flurry2(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.punches = Configs.requireInt(this.config, "punches");
        if (this.punches <= 0) {
            throw new IllegalArgumentException("Flurry2 punches must be > 0, got " + this.punches);
        }
        double durationTicks = Configs.requireDouble(this.config, "barrage_duration") * 20;
        this.intervalTicks = Math.max(1, (int) Math.round(durationTicks / punches));
        this.range = Configs.requireDouble(this.config, "range");
        this.coneRadius = Configs.requireDouble(this.config, "cone_radius");
        this.selfSpeedMultiplier = Configs.requireDouble(this.config, "self_speed_multiplier");
        this.stepImpulse = Configs.requireDouble(this.config, "step_impulse");
        this.punchScale = (float) Configs.requireDouble(this.config, "punch_scale");
        this.punchDisplayTicks = Configs.requireInt(this.config, "punch_display_ticks");
        this.punchModel = ModelRef.parse(Configs.requireSection(this.config, "visuals.punch_model"));
        this.punchSound = SoundEffect.optional(this.config, "visuals.punch_sound");
        this.hitSound = SoundEffect.optional(this.config, "visuals.hit_sound");

        this.finisherDamage = Configs.requireDouble(this.config, "finisher_damage");
        this.finisherKnockback = Configs.requireDouble(this.config, "finisher_knockback");
        this.finisherVertical = Configs.requireDouble(this.config, "finisher_vertical_knockback");
        this.finisherScale = (float) Configs.requireDouble(this.config, "finisher_scale");
        this.finisherSound = SoundEffect.optional(this.config, "visuals.finisher_sound");
        this.maxActiveMs = (punches + 1) * intervalTicks * Heroes.MS_PER_TICK + ACTIVE_SAFETY_BUFFER_MS;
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
        punchesLeft = punches + 1; // rapid punches + crisp finisher
        timer = 0;
        tickCount = 0;
        hero.getAttributes().addSpeedMultiplier(controller, this, selfSpeedMultiplier);
        if (stepImpulse > 0) {
            Vector forward = controller.getEyeLocation().getDirection().setY(0);
            if (forward.lengthSquared() > 1e-6) {
                Vector v = forward.normalize().multiply(stepImpulse);
                v.setY(Math.max(controller.getVelocity().getY(), 0.05));
                controller.setVelocity(v);
            }
        }
        Afterimage2.spawn(hero, 6, true);
    }

    @Override
    protected void onActiveTick(Hero hero) {
        Controller controller = hero.getController();
        LivingEntity self = controller.getEntity();
        if (hero.isRespawning()) {
            deactivateNow(hero);
            return;
        }
        if (++tickCount % 3 == 0) {
            mirror = !mirror;
            Afterimage2.spawn(hero, 5, mirror);
        }
        if (punchesLeft <= 0) {
            deactivateNow(hero);
            return;
        }
        if (--timer > 0) return;
        timer = intervalTicks;
        if (punchesLeft == 1) finisher(hero, controller, self);
        else punch(hero, controller, self);
        if (!isActive()) return;
        if (--punchesLeft <= 0) {
            deactivateNow(hero);
        }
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

        ThreadLocalRandom rng = ThreadLocalRandom.current();
        Vector side = new Vector(-dir.getZ(), 0, dir.getX());
        if (side.lengthSquared() < 1.0E-6) side = new Vector(1, 0, 0);
        side.normalize();
        Vector up = side.clone().crossProduct(dir).normalize();
        double ahead = 1.1 + rng.nextDouble() * Math.max(0.1, range - 1.8);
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

    private void finisher(Hero hero, Controller controller, LivingEntity self) {
        Location eye = controller.getEyeLocation();
        Vector dir = eye.getDirection().normalize();
        for (LivingEntity victim : Hitbox.cone(eye, dir, coneRadius, range)
                .exclude(self)
                .excludeTeammates(self)
                .checkWalls(true)
                .filter(v -> PracticeManager.isWithinPracticeBounds(hero, v.getLocation()))
                .attackDamage(finisherDamage)
                .get()) {
            hit(hero, victim).damage(finisherDamage).knockback(finisherKnockback)
                    .verticalKnockback(finisherVertical).direction(dir).execute();
            hitSound.play(victim.getEyeLocation(), controller);
            Location at = victim.getLocation().add(0, victim.getHeight() * 0.5, 0);
            FINISHER_VICTIM_SPARKS.spawn(at);
            FINISHER_VICTIM_DUST.spawn(at);
        }
        Location fist = eye.clone().add(dir.clone().multiply(1.9));
        ItemDisplayBuilder.create(fist)
                .modelData(punchModel, hero.getSkin().getId())
                .scale(finisherScale)
                .oriented(dir, 0)
                .lifetime(6)
                .spawn();
        SONIC_BOOM.spawn(eye.clone().add(dir.clone().multiply(2.2)));
        controller.swingMainHand();
        finisherSound.play(eye, controller);
    }

    @Override
    protected void onDeactivate(Hero hero) {
        punchesLeft = 0;
        timer = 0;
        if (hero.getController() != null) {
            hero.getAttributes().removeSpeedModifier(hero.getController(), this);
        }
    }

    @Override
    protected void onActiveOwnerLost(Hero hero) {
        Afterimage2.clearFor(hero);
    }
}
