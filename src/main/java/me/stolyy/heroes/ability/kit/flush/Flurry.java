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
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Flush's Secondary ({@code type: flurry}): immediate rapid punch flurry with flashing fist
 * displays, trailing afterimages, a small move-speed boost, and a launching finisher punch.
 * Also supports afterimage echoes spawned by {@link AfterimageUlt}.
 */
public class Flurry extends ActiveAbility {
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
    private final double knockbackTakenMult;
    private final float punchScale;
    private final int punchDisplayTicks;
    private final ModelRef punchModel;
    private final SoundEffect punchSound;
    private final SoundEffect hitSound;
    private final double finisherRange;
    private final double finisherNearRadius;
    private final double finisherFarRadius;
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
    private final List<EchoFlurry> echoes = new ArrayList<>();

    public Flurry(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.punches = Configs.requireInt(this.config, "punches");
        if (this.punches <= 0) {
            throw new IllegalArgumentException("Flurry punches must be > 0, got " + this.punches);
        }
        double durationTicks = Configs.requireDouble(this.config, "barrage_duration") * 20;
        this.intervalTicks = Math.max(1, (int) Math.round(durationTicks / punches));
        this.range = Configs.requireDouble(this.config, "range");
        this.coneRadius = Configs.requireDouble(this.config, "cone_radius");
        this.selfSpeedMultiplier = Configs.requireDouble(this.config, "self_speed_multiplier");
        this.stepImpulse = Configs.requireDouble(this.config, "step_impulse");
        this.knockbackTakenMult = Configs.requireDouble(this.config, "knockback_taken_mult");
        this.punchScale = (float) Configs.requireDouble(this.config, "punch_scale");
        this.punchDisplayTicks = Configs.requireInt(this.config, "punch_display_ticks");
        this.punchModel = ModelRef.parse(Configs.requireSection(this.config, "visuals.punch_model"));
        this.punchSound = SoundEffect.optional(this.config, "visuals.punch_sound");
        this.hitSound = SoundEffect.optional(this.config, "visuals.hit_sound");

        this.finisherRange = Configs.requireDouble(this.config, "finisher_range");
        this.finisherNearRadius = Configs.requireDouble(this.config, "finisher_near_radius");
        this.finisherFarRadius = Configs.requireDouble(this.config, "finisher_far_radius");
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
        punchesLeft = punches + 1;
        timer = 0;
        tickCount = 0;
        hero.getAttributes().addSpeedMultiplier(controller, this, selfSpeedMultiplier);
        hero.getAttributes().addKnockbackTakenMultiplier(this, knockbackTakenMult);
        if (stepImpulse > 0) {
            Vector forward = controller.getEyeLocation().getDirection().setY(0);
            if (forward.lengthSquared() > 1e-6) {
                Vector v = forward.normalize().multiply(stepImpulse);
                v.setY(Math.max(controller.getVelocity().getY(), 0.05));
                controller.setVelocity(v);
            }
        }
        Afterimage.spawn(hero, 6, true);

        Location feet = controller.getLocation();
        Location eye = controller.getEyeLocation();
        Vector dir = eye.getDirection().normalize();
        hero.findAbility(AfterimageUlt.class)
                .filter(AfterimageUlt::isActive)
                .ifPresent(ult -> ult.recordFlurry(hero, feet, eye, dir));
    }

    /** Runs an independent afterimage echo of the punch flurry from a fixed origin and aim. */
    void fireEcho(Hero hero, Location eye, Vector dir, double damageMult) {
        if (eye.getWorld() == null || dir.lengthSquared() < 1e-9) return;
        echoes.add(new EchoFlurry(eye.clone(), dir.clone().normalize(), damageMult));
    }

    @Override
    protected void onAlwaysTick(Hero hero) {
        if (!echoes.isEmpty()) {
            Controller controller = hero.getController();
            LivingEntity self = controller != null ? controller.getEntity() : null;
            if (self == null) {
                echoes.clear();
                return;
            }
            for (EchoFlurry echo : new ArrayList<>(echoes)) {
                if (!echoes.contains(echo)) continue;
                if (echo.tick(hero, controller, self)) {
                    echoes.remove(echo);
                }
            }
        }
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
            Afterimage.spawn(hero, 5, mirror);
        }
        if (punchesLeft <= 0) {
            deactivateNow(hero);
            return;
        }
        if (--timer > 0) return;
        timer = intervalTicks;
        Location eye = controller.getEyeLocation();
        Vector dir = eye.getDirection().normalize();
        if (punchesLeft == 1) finisherAt(hero, controller, self, eye, dir, 1.0, true);
        else punchAt(hero, controller, self, eye, dir, 1.0, true);
        if (!isActive()) return;
        if (--punchesLeft <= 0) {
            deactivateNow(hero);
        }
    }

    private void punchAt(Hero hero, Controller controller, LivingEntity self,
                         Location eye, Vector dir, double mult, boolean swingHand) {
        for (LivingEntity victim : Hitbox.cone(eye, dir, coneRadius, range)
                .exclude(self)
                .excludeTeammates(self)
                .checkWalls(true)
                .filter(v -> PracticeManager.isWithinPracticeBounds(hero, v.getLocation()))
                .get()) {
            hit(hero, victim)
                    .damage(damage * mult)
                    .knockback(knockback * mult)
                    .direction(dir)
                    .execute();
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
        if (swingHand) controller.swingMainHand();
        punchSound.play(eye, controller);
    }

    private void finisherAt(Hero hero, Controller controller, LivingEntity self,
                            Location eye, Vector dir, double mult, boolean swingHand) {
        for (LivingEntity victim : Hitbox.cone(eye, dir, finisherNearRadius, finisherFarRadius, finisherRange)
                .exclude(self)
                .excludeTeammates(self)
                .checkWalls(true)
                .filter(v -> PracticeManager.isWithinPracticeBounds(hero, v.getLocation()))
                .attackDamage(finisherDamage * mult)
                .get()) {
            hit(hero, victim)
                    .damage(finisherDamage * mult)
                    .knockback(finisherKnockback * mult)
                    .verticalKnockback(finisherVertical)
                    .direction(dir)
                    .execute();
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
        SONIC_BOOM.spawn(eye.clone().add(dir.clone().multiply(2.0)));
        if (swingHand) controller.swingMainHand();
        finisherSound.play(eye, controller);
    }

    @Override
    protected void onDeactivate(Hero hero) {
        hero.getAttributes().removeSpeedModifier(hero.getController(), this);
        hero.getAttributes().removeKnockbackTakenModifier(this);
        punchesLeft = 0;
    }

    @Override
    protected void onActiveOwnerLost(Hero hero) {
        echoes.clear();
        Afterimage.clearFor(hero);
    }

    private final class EchoFlurry {
        private final Location eye;
        private final Vector dir;
        private final double mult;
        private int remaining = punches + 1;
        private int wait = 0;

        EchoFlurry(Location eye, Vector dir, double mult) {
            this.eye = eye;
            this.dir = dir;
            this.mult = mult;
        }

        boolean tick(Hero hero, Controller controller, LivingEntity self) {
            if (remaining <= 0) return true;
            if (--wait > 0) return false;
            wait = intervalTicks;
            if (remaining == 1) finisherAt(hero, controller, self, eye, dir, mult, false);
            else punchAt(hero, controller, self, eye, dir, mult, false);
            return --remaining <= 0;
        }
    }
}
