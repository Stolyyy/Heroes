package me.stolyy.heroes.ability.kit.tinmanator;

import me.stolyy.heroes.ability.kit.redpool.Crater;
import me.stolyy.heroes.ability.template.ActiveAbility;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.mechanics.StatusEffects;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.physics.Interactions;
import me.stolyy.heroes.physics.WallDetection;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.util.GameConfigManager;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.AbstractDisplayBuilder;
import me.stolyy.heroes.vfx.effect.DisplayTags;
import me.stolyy.heroes.vfx.effect.ItemDisplayBuilder;
import me.stolyy.heroes.vfx.effect.ParticleBuilder;
import me.stolyy.heroes.vfx.effect.RideDisplay;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import org.bukkit.Input;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Kebabercycle (SMASH). Mounts Tinmanator on a supercharged motorcycle for {@code skewer_window}
 * seconds, skewering enemies onto the front of the bike. Once at least one enemy is skewered, a
 * separate {@code skewered_duration} timer begins; crashing into a wall or running out of time
 * triggers a massive explosion that scorches full solid blocks (without removing them), throws
 * Tinmanator into the air and ends the ult.
 */
public class Kebabercycle extends ActiveAbility {
    private static final Object RIDE_KEY = new Object();
    private static final double RIDER_WIDTH = 0.6;
    private static final double RIDER_HEIGHT = 1.8;

    private static final ParticleBuilder TRAIL_FLAME = ParticleBuilder.of(Particle.FLAME)
            .count(2).offset(0.1, 0.1, 0.1).extra(0.02);
    private static final ParticleBuilder TRAIL_SMOKE = ParticleBuilder.of(Particle.LARGE_SMOKE)
            .count(1).offset(0.1, 0.1, 0.1).extra(0.01);
    private static final ParticleBuilder SKEWER_SPARK = ParticleBuilder.of(Particle.CRIT)
            .count(14).offset(0.25, 0.3, 0.25).extra(0.25);

    private enum Phase { NONE, SEEK, SKEWERED }

    private final double rideSpeed;
    private final double steerBlend;
    private final double gravity;
    private final double hopPower;
    private final double rideKnockbackTaken;
    private final double rideDamageTaken;
    private final int skewerWindowTicks;
    private final int skeweredDurationTicks;
    private final boolean crashBeforeSkewer;
    private final double skewerRadius;
    private final double skewerDamage;
    private final double skewerSpacing;
    private final int maxSkewered;

    private final double blastRadius;
    private final double verticalKnockback;
    private final Crater crater;

    private final double selfLaunch;

    private final StatusEffects.Spec lockStatus;
    private final SoundEffect engineSound;
    private final SoundEffect skewerSound;
    private final SoundEffect blastSound;

    private Phase phase = Phase.NONE;
    private int phaseTicks;
    private int age;

    // Riding state
    private @Nullable RideDisplay ride;
    private @Nullable UUID trackedBikeId;
    private @Nullable ItemDisplay bikeDisplay;
    private Vector heading = new Vector(0, 0, 1);
    private double vy;
    private final List<LivingEntity> skewered = new ArrayList<>();

    public Kebabercycle(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.rideSpeed = Configs.requireDouble(this.config, "ride_speed");
        this.steerBlend = Configs.requireDouble(this.config, "steer_blend");
        this.gravity = Configs.requireDouble(this.config, "gravity");
        this.hopPower = Configs.requireDouble(this.config, "hop_power");
        this.rideKnockbackTaken = Configs.requireDouble(this.config, "ride_knockback_taken");
        this.rideDamageTaken = Configs.requireDouble(this.config, "ride_damage_taken");
        double skewerWindowSec = Configs.requireDouble(this.config, "skewer_window");
        double skeweredDurationSec = Configs.requireDouble(this.config, "skewered_duration");
        this.skewerWindowTicks = Math.max(1, (int) Math.round(skewerWindowSec * 20));
        this.skeweredDurationTicks = Math.max(1, (int) Math.round(skeweredDurationSec * 20));
        this.crashBeforeSkewer = Configs.requireBoolean(this.config, "crash_before_skewer");
        this.skewerRadius = Configs.requireDouble(this.config, "skewer_radius");
        this.skewerDamage = Configs.requireDouble(this.config, "skewer_damage");
        this.skewerSpacing = Configs.requireDouble(this.config, "skewer_spacing");
        this.maxSkewered = Configs.requireInt(this.config, "max_skewered");

        this.blastRadius = Configs.requireDouble(this.config, "blast_radius");
        this.verticalKnockback = Configs.requireDouble(this.config, "vertical_knockback");
        this.crater = new Crater(Configs.requireSection(this.config, "crater"));

        this.selfLaunch = Configs.requireDouble(this.config, "self_launch");

        this.lockStatus = StatusEffects.Spec.fromConfigIndefinite(this.config);
        this.engineSound = SoundEffect.optional(this.config, "visuals.engine_sound");
        this.skewerSound = SoundEffect.optional(this.config, "visuals.skewer_sound");
        this.blastSound = SoundEffect.optional(this.config, "visuals.blast_sound");

        // Ensure ActiveAbility's timer covers the longest possible SEEK + SKEWERED chain.
        this.activeDuration = (long) Math.ceil((skewerWindowSec + skeweredDurationSec + 1.0) * 1000.0);
    }

    static boolean isBusy(Hero hero) {
        return hero.findAbility(Kebabercycle.class)
                .map(k -> k.isActive() || k.isWindingUp() || k.phase != Phase.NONE)
                .orElse(false);
    }

    @Override
    protected void onActivate(Hero hero) {
        Controller c = hero.getController();
        LivingEntity self = c.getEntity();
        Motorcycle moto = hero.requireAbility(Motorcycle.class);
        if (moto.isRiding()) {
            moto.dismount(hero, false);
        }

        Location at = self.getLocation();
        double seatHeight = moto.seatHeight();
        Location seatLoc = at.clone().add(0, seatHeight, 0);
        if (!WallDetection.isStandingClear(at.getWorld(), seatLoc, RIDER_WIDTH, RIDER_HEIGHT)) {
            seatLoc = at.clone();
        }

        Vector look = at.getDirection().setY(0);
        heading = look.lengthSquared() > 1.0E-6 ? look.normalize() : new Vector(0, 0, 1);
        vy = 0;
        age = 0;
        phaseTicks = 0;
        phase = Phase.SEEK;
        skewered.clear();

        ItemDisplay display = ItemDisplayBuilder.create(seatLoc)
                .tag(DisplayTags.VFX_DISPLAY)
                .modelData(moto.bikeModel(), hero.getSkin().getId())
                .scale(moto.bikeScale())
                .spawn();
        trackedBikeId = display.getUniqueId();
        TinmanatorListener.trackBike(trackedBikeId);
        ride = RideDisplay.mount(hero, display, moto.interpolationTicks());
        bikeDisplay = display;
        aimBike(moto);

        hero.getAttributes().addKnockbackTakenMultiplier(RIDE_KEY, rideKnockbackTaken);
        hero.getAttributes().addDamageTakenMultiplier(RIDE_KEY, rideDamageTaken);
        StatusEffects.applyTo(self, lockStatus, this, hero, null);
    }

    @Override
    protected void onActiveTick(Hero hero) {
        tickRide(hero);
    }

    // ------------------------------------------------------------------ Ride & Skewer phases

    private void tickRide(Hero hero) {
        Controller c = hero.getController();
        LivingEntity self = c.getEntity();
        Motorcycle moto = hero.requireAbility(Motorcycle.class);

        if (ride == null || !ride.isValid() || bikeDisplay == null || !bikeDisplay.isValid()
                || !bikeDisplay.getPassengers().contains(self)) {
            detonate(hero, self.getLocation().add(0, 0.8, 0));
            return;
        }

        age++;
        phaseTicks++;
        World world = self.getWorld();
        double seatHeight = moto.seatHeight();
        Location at = ride.location().subtract(0, seatHeight, 0);
        double boxHeight = RIDER_HEIGHT + seatHeight;

        Vector look = self.getLocation().getDirection().setY(0);
        if (look.lengthSquared() > 1.0E-6) {
            heading = heading.clone().multiply(1.0 - steerBlend).add(look.normalize().multiply(steerBlend)).normalize();
        }

        BikePhysics.Step probe = BikePhysics.step(world, at.toVector(), heading, 0, vy, 0, 0.3, boxHeight);
        if (self instanceof Player p && Interactions.isRealPlayer(p)) {
            Input input = p.getCurrentInput();
            if (input.isJump() && probe.grounded() && vy <= 0) {
                vy = hopPower;
            }
        }

        BikePhysics.Step step = BikePhysics.step(world, at.toVector(), heading, rideSpeed, vy, gravity, 0.3, boxHeight);
        vy = step.vy();
        Location next = step.pos().toLocation(world);
        ride.moveTo(next.clone().add(0, seatHeight, 0));
        aimBike(moto);
        c.setFallDistance(0);

        if (age % 2 == 0) {
            TRAIL_FLAME.spawn(next.clone().subtract(heading.clone().multiply(1.1)).add(0, 0.4, 0));
            TRAIL_SMOKE.spawn(next.clone().subtract(heading.clone().multiply(1.2)).add(0, 0.45, 0));
        }
        if (age % 6 == 0) {
            engineSound.play(next);
        }

        // Prune invalid skewered victims
        skewered.removeIf(v -> !v.isValid() || v.isDead() || !v.getWorld().equals(world) || !Hitbox.isAlive(v));

        // Probe front of bike to skewer enemies
        Location skewerCenter = next.clone().add(0, 0.9, 0)
                .add(heading.clone().multiply(1.0 + skewerSpacing * skewered.size()));
        if (skewered.size() < maxSkewered && PracticeManager.isWithinPracticeBounds(hero, skewerCenter)) {
            for (LivingEntity victim : Hitbox.sphere(skewerCenter, skewerRadius)
                    .exclude(self)
                    .excludeTeammates(self)
                    .filter(v -> PracticeManager.isWithinPracticeBounds(hero, v.getLocation()))
                    .checkWalls(true)
                    .attackDamage(skewerDamage)
                    .get()) {
                if (skewered.size() >= maxSkewered) break;
                if (skewered.contains(victim)) continue;
                if (!hit(hero, victim).damage(skewerDamage).knockback(0).execute()) continue;
                skewered.add(victim);
                SKEWER_SPARK.spawn(victim.getLocation().add(0, 1.0, 0));
                skewerSound.play(victim.getLocation(), c);
                if (phase == Phase.SEEK) {
                    phase = Phase.SKEWERED;
                    phaseTicks = 0;
                    c.sendActionBar(GameConfigManager.getMessage("ability.tinmanator.kebabercycle-skewered",
                            Map.of("count", String.valueOf(skewered.size()))));
                }
            }
        }

        // Carry skewered victims pinned in front of the bike
        for (int i = 0; i < skewered.size(); i++) {
            LivingEntity v = skewered.get(i);
            if (!v.isValid() || v.isDead() || !v.getWorld().equals(world) || !Hitbox.isAlive(v)) continue;
            Location want = next.clone().add(0, 0.9, 0).add(heading.clone().multiply(1.1 + skewerSpacing * (i + 1)));
            Location vChest = v.getLocation().add(0, v.getHeight() * 0.55, 0);
            Vector pull = want.toVector().subtract(vChest.toVector());
            Interactions.applyVelocity(v, heading.clone().multiply(rideSpeed).add(pull.multiply(0.55)));
            v.setFallDistance(0);
        }

        boolean crashed = step.blocked() && (phase == Phase.SKEWERED || crashBeforeSkewer);
        boolean timedOut = (phase == Phase.SEEK && phaseTicks >= skewerWindowTicks)
                || (phase == Phase.SKEWERED && phaseTicks >= skeweredDurationTicks);
        if (crashed || timedOut) {
            detonate(hero, next.clone().add(0, 0.9, 0));
        }
    }

    private void aimBike(Motorcycle moto) {
        if (bikeDisplay == null || !bikeDisplay.isValid()) return;
        bikeDisplay.setInterpolationDelay(0);
        bikeDisplay.setTransformation(new Transformation(
                new Vector3f(0, (float) -moto.seatHeight(), 0),
                AbstractDisplayBuilder.calculateRotation(moto.modelHeading(heading)),
                new Vector3f(moto.bikeScale(), moto.bikeScale(), moto.bikeScale()),
                new Quaternionf()));
    }

    private void dismountUltBike(Hero hero) {
        if (trackedBikeId != null) {
            TinmanatorListener.untrackBike(trackedBikeId);
            trackedBikeId = null;
        }
        bikeDisplay = null;
        if (ride != null) {
            RideDisplay r = ride;
            ride = null;
            r.dismountAndRemove(hero);
        }
        hero.getAttributes().removeKnockbackTakenModifier(RIDE_KEY);
        hero.getAttributes().removeDamageTakenModifier(RIDE_KEY);
    }

    // ------------------------------------------------------------------ Explosion & Scorch

    private void detonate(Hero hero, Location center) {
        Controller c = hero.getController();
        LivingEntity self = c.getEntity();
        dismountUltBike(hero);
        skewered.clear();
        WallDetection.unstick(c);

        World w = center.getWorld();
        double s = blastRadius / 5.5;
        w.spawnParticle(Particle.EXPLOSION_EMITTER, center, (int) Math.max(1, Math.round(2 * s)), 0.7 * s, 0.5 * s, 0.7 * s, 0);
        w.spawnParticle(Particle.FLAME, center, (int) (100 * s), 1.8 * s, 1.3 * s, 1.8 * s, 0.2);
        w.spawnParticle(Particle.LARGE_SMOKE, center, (int) (60 * s), 2.0 * s, 1.4 * s, 2.0 * s, 0.08);
        blastSound.play(center);

        if (PracticeManager.isWithinPracticeBounds(hero, center)) {
            for (LivingEntity victim : Hitbox.sphere(center, blastRadius)
                    .exclude(self)
                    .excludeTeammates(self)
                    .filter(v -> PracticeManager.isWithinPracticeBounds(hero, v.getLocation()))
                    .get()) {
                hit(hero, victim)
                        .damage(damage)
                        .knockback(knockback)
                        .verticalKnockback(verticalKnockback)
                        .fromLocation(center)
                        .execute();
            }
        }

        // Scorch full solid blocks only (Redpool's scorch palette, no air carving).
        crater.scorchFullBlocks(hero, self, center.clone().add(0, -0.5, 0));

        deactivateNow(hero);
        c.setVelocity(new Vector(0, selfLaunch, 0));
    }

    // ------------------------------------------------------------------ Knockback & teardown

    @Override
    public void onKnockbackTaken(Hero hero, Entity source, Vector knockback) {
        if ((phase == Phase.SEEK || phase == Phase.SKEWERED) && ride != null && ride.isValid()) {
            if (knockback.length() < 1.2) return;
            LivingEntity player = hero.getController().getEntity();
            Vector safeKnockback = WallDetection.clampToWalls(
                    player.getWorld(), player.getBoundingBox().expand(0.15), knockback);
            ride.moveTo(ride.location().add(safeKnockback));
        }
    }

    @Override
    protected void onDeactivate(Hero hero) {
        phase = Phase.NONE;
        phaseTicks = 0;
        skewered.clear();
        dismountUltBike(hero);
        StatusEffects.removeAllFrom(this);
    }

    @Override
    protected void onActiveDeath(Hero hero) {
        StatusEffects.removeAllFrom(this);
    }

    @Override
    protected void onActiveOwnerLost(Hero hero) {
        StatusEffects.removeAllFrom(this);
    }
}
