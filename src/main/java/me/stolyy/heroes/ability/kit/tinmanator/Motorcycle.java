package me.stolyy.heroes.ability.kit.tinmanator;

import me.stolyy.heroes.ability.template.BaseAbility;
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
import me.stolyy.heroes.vfx.effect.ModelRef;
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

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Motorcycle (TICK passive). Tap Shift to mount or dismount: W throttles, S brakes, steer with
 * camera, Space hops. Mounting has an activation cooldown ({@code cooldown}) and runs on energy
 * (fuel), takes Botmobile-style thresholded knockback while riding, rams enemies scaled by speed,
 * and preserves momentum on dismount.
 */
public class Motorcycle extends BaseAbility {
    private static final double RIDER_WIDTH = 0.6;
    private static final double RIDER_HEIGHT = 1.8;

    private static final ParticleBuilder CRASH_CRIT = ParticleBuilder.of(Particle.CRIT)
            .count(8).offset(0.2, 0.2, 0.2).extra(0.2);
    private static final ParticleBuilder EXHAUST_SMOKE = ParticleBuilder.of(Particle.SMOKE)
            .count(1).offset(0.05, 0.05, 0.05).extra(0.01);

    private final double maxSpeed, acceleration, brake, coastDrag, gravity, hopPower;
    private final float mountMinEnergy, drainPerTick;
    private final double minRamSpeed;
    private final long hitGraceMs;
    private final double knockbackMultiplier, knockbackThreshold;
    private final ModelRef bikeModel;
    private final float bikeScale;
    private final double bikeYawOffset;
    private final double seatHeight;
    private final int interpolationTicks;
    private final SoundEffect startSound, engineSound, ramSound, stopSound;

    private @Nullable RideDisplay ride;
    private @Nullable UUID trackedId;
    private @Nullable ItemDisplay bikeDisplay;
    private Vector heading = new Vector(0, 0, 1);
    private double speed;
    private double vy;
    private int age;
    private boolean wasHoldingShift;
    private final Map<UUID, Long> hitHistory = new HashMap<>();

    public Motorcycle(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.maxSpeed = Configs.requireDouble(this.config, "max_speed");
        this.acceleration = Configs.requireDouble(this.config, "acceleration");
        this.brake = Configs.requireDouble(this.config, "brake");
        this.coastDrag = Configs.requireDouble(this.config, "coast_drag");
        this.gravity = Configs.requireDouble(this.config, "gravity");
        this.hopPower = Configs.requireDouble(this.config, "hop_power");
        this.mountMinEnergy = (float) Configs.requireDouble(this.config, "mount_min_energy");
        this.drainPerTick = (float) Configs.requireDouble(this.config, "drain_per_tick");
        this.minRamSpeed = Configs.requireDouble(this.config, "min_ram_speed");
        this.hitGraceMs = (long) (Configs.requireDouble(this.config, "hit_grace") * 1000);
        this.knockbackMultiplier = Configs.requireDouble(this.config, "knockback_multiplier");
        this.knockbackThreshold = Configs.requireDouble(this.config, "knockback_threshold");
        this.bikeModel = ModelRef.parse(Configs.requireSection(this.config, "visuals.bike_model"));
        this.bikeScale = (float) Configs.requireDouble(this.config, "bike_scale");
        this.bikeYawOffset = Configs.requireDouble(this.config, "bike_yaw_offset");
        this.seatHeight = Configs.requireDouble(this.config, "seat_height");
        this.interpolationTicks = RideDisplay.requireInterpolationTicks(this.config, "visuals.interpolation_ticks");
        this.startSound = SoundEffect.optional(this.config, "visuals.start_sound");
        this.engineSound = SoundEffect.optional(this.config, "visuals.engine_sound");
        this.ramSound = SoundEffect.optional(this.config, "visuals.ram_sound");
        this.stopSound = SoundEffect.optional(this.config, "visuals.stop_sound");
    }

    @Override
    public void perform(Hero hero) {} // TICK passive: never cast

    boolean isRiding() {
        return ride != null;
    }

    @Nullable Location bikeLocation() {
        return ride != null && ride.isValid() ? ground() : null;
    }

    Vector heading() {
        return heading.clone();
    }

    double speed() {
        return speed;
    }

    ModelRef bikeModel() {
        return bikeModel;
    }

    float bikeScale() {
        return bikeScale;
    }

    double seatHeight() {
        return seatHeight;
    }

    int interpolationTicks() {
        return interpolationTicks;
    }

    /** Heading adjusted by {@code bike_yaw_offset} for models not authored facing +Z. */
    Vector modelHeading(Vector dir) {
        return dir.clone().rotateAroundY(Math.toRadians(bikeYawOffset));
    }

    private static boolean holdingShift(LivingEntity self) {
        return self instanceof Player p && Interactions.isRealPlayer(p) && p.getCurrentInput().isSneak();
    }

    private static boolean isStatusBlocked(Hero hero, LivingEntity self) {
        return hero.status().blocks(StatusEffects.Restriction.MOVE)
                || hero.status().blocks(StatusEffects.Restriction.ABILITIES)
                || StatusEffects.isHeld(self);
    }

    @Override
    protected void onTick(Hero hero) {
        Controller controller = hero.getController();
        LivingEntity self = controller.getEntity();
        boolean holdingShift = holdingShift(self);
        boolean sneakPressed = holdingShift && !wasHoldingShift;
        wasHoldingShift = holdingShift;

        if (Kebabercycle.isBusy(hero)) {
            if (ride != null) dismount(hero, false);
            return;
        }

        if (ride == null) {
            if (!sneakPressed || hero.isRespawning() || isStatusBlocked(hero, self)) return;
            if (self.isInsideVehicle()) return;
            long remainingMs = cooldown.getTimeRemaining();
            if (remainingMs > 0) {
                controller.sendActionBar(GameConfigManager.getMessage("ability.tinmanator.bike-cooldown",
                        Map.of("seconds", String.format("%.1f", remainingMs / 1000.0))));
                return;
            }
            if (hero.getEnergy().getCurrentEnergy() < mountMinEnergy) {
                controller.sendActionBar(GameConfigManager.getMessage("ability.tinmanator.out-of-fuel"));
                return;
            }
            mount(hero);
            return;
        }

        boolean statusBlocked = isStatusBlocked(hero, self);
        boolean outOfFuel = hero.getEnergy().getCurrentEnergy() <= 0;
        boolean stillMounted = bikeDisplay != null && bikeDisplay.isValid() && bikeDisplay.getPassengers().contains(self);
        if (sneakPressed || hero.isRespawning() || !ride.isValid() || !stillMounted || outOfFuel || statusBlocked) {
            dismount(hero, !statusBlocked && !hero.isRespawning());
            return;
        }
        drive(hero, controller, (Player) self);
    }

    private void mount(Hero hero) {
        Controller controller = hero.getController();
        LivingEntity self = controller.getEntity();
        Location at = self.getLocation();
        Location seatLoc = at.clone().add(0, seatHeight, 0);
        if (!WallDetection.isStandingClear(at.getWorld(), seatLoc, RIDER_WIDTH, RIDER_HEIGHT)) {
            return;
        }
        Vector look = at.getDirection().setY(0);
        if (look.lengthSquared() > 1.0E-6) heading = look.normalize();
        // Grounded: measured velocity carries a running start. Airborne: the entity velocity (which
        // includes knockback) is flattened and capped, so mounting cancels launches and stops falls.
        Vector v = (WallDetection.isGrounded(self) ? hero.getMeasuredVelocity() : self.getVelocity()).setY(0);
        speed = Math.min(maxSpeed, v.length());
        vy = 0;
        hitHistory.clear();
        ItemDisplay display = ItemDisplayBuilder.create(seatLoc)
                .tag(DisplayTags.VFX_DISPLAY)
                .modelData(bikeModel, hero.getSkin().getId())
                .scale(bikeScale)
                .spawn();
        trackedId = display.getUniqueId();
        TinmanatorListener.trackBike(trackedId);
        ride = RideDisplay.mount(hero, display, interpolationTicks);
        bikeDisplay = display;
        aimBike();
        hero.getAttributes().addKnockbackTakenMultiplier(this, knockbackMultiplier);
        hero.getEnergy().blockRegen(this);
        cooldown.start();
        startSound.play(at);
    }

    /** Dismounts the bike, keeping its momentum when {@code carry} is true. */
    void dismount(Hero hero, boolean carry) {
        if (ride == null) return;
        Controller controller = hero.getController();
        Location at = ride.location();
        untrack();
        RideDisplay r = ride;
        ride = null;
        bikeDisplay = null;
        r.dismountAndRemove(hero);
        hero.getAttributes().removeKnockbackTakenModifier(this);
        hero.getEnergy().unblockRegen(this);
        if (controller != null && controller.getEntity() != null && !hero.isRespawning()) {
            WallDetection.unstick(controller);
            if (carry) controller.setVelocity(heading.clone().multiply(speed * 0.9).setY(Math.max(0.15, vy)));
            stopSound.play(at);
        }
        speed = 0;
    }

    private void aimBike() {
        if (bikeDisplay == null || !bikeDisplay.isValid()) return;
        bikeDisplay.setInterpolationDelay(0);
        bikeDisplay.setTransformation(new Transformation(
                new Vector3f(0, (float) -seatHeight, 0),
                AbstractDisplayBuilder.calculateRotation(modelHeading(heading)),
                new Vector3f(bikeScale, bikeScale, bikeScale),
                new Quaternionf()));
    }

    private Location ground() {
        return ride.location().subtract(0, seatHeight, 0);
    }

    private void untrack() {
        if (trackedId != null) TinmanatorListener.untrackBike(trackedId);
        trackedId = null;
    }

    private void drive(Hero hero, Controller controller, Player player) {
        age++;
        Input input = player.getCurrentInput();
        World world = player.getWorld();
        Location at = ground();
        double boxHeight = RIDER_HEIGHT + seatHeight;

        Vector look = player.getLocation().getDirection().setY(0);
        if (look.lengthSquared() > 1.0E-6) {
            heading = heading.clone().multiply(0.55).add(look.normalize().multiply(0.45)).normalize();
        }

        if (input.isForward()) speed = Math.min(maxSpeed, speed + acceleration);
        else if (input.isBackward()) speed = Math.max(0, speed - brake);
        else speed = Math.max(0, speed * (1 - coastDrag));

        BikePhysics.Step probe = BikePhysics.step(world, at.toVector(), heading, 0, vy, 0, 0.3, boxHeight);
        if (input.isJump() && probe.grounded() && vy <= 0) vy = hopPower;

        BikePhysics.Step step = BikePhysics.step(world, at.toVector(), heading, speed, vy, gravity, 0.3, boxHeight);
        vy = step.vy();
        if (step.blocked() && speed > 0.2) {
            speed *= 0.3;
            CRASH_CRIT.spawn(at.clone().add(heading).add(0, 0.6, 0));
        }
        Location next = step.pos().toLocation(world);
        ride.moveTo(next.clone().add(0, seatHeight, 0));
        aimBike();
        controller.setFallDistance(0);

        hero.getEnergy().changeEnergy(-drainPerTick);
        if (speed > 0.15 && age % 2 == 0) {
            EXHAUST_SMOKE.spawn(next.clone().subtract(heading.clone().multiply(1.1)).add(0, 0.3, 0));
        }
        if (age % 10 == 0) engineSound.play(next);

        if (speed < minRamSpeed) return;
        long now = System.currentTimeMillis();
        LivingEntity self = controller.getEntity();
        Location ramCenter = next.clone().add(0, 0.9, 0).add(heading.clone().multiply(0.6));
        if (!PracticeManager.isWithinPracticeBounds(hero, ramCenter)) return;
        for (LivingEntity victim : Hitbox.sphere(ramCenter, radius)
                .exclude(self)
                .excludeTeammates(self)
                .filter(v -> PracticeManager.isWithinPracticeBounds(hero, v.getLocation()))
                .checkWalls(true)
                .attackDamage(damage * Math.min(1.0, speed / maxSpeed))
                .get()) {
            Long last = hitHistory.get(victim.getUniqueId());
            if (last != null && now - last < hitGraceMs) continue;
            double mult = Math.min(1.0, speed / maxSpeed);
            // Grace before hit(): hit() charges ult even when execute() then rejects the victim
            // (spawn protection), so a rejected ram must not retry every tick.
            hitHistory.put(victim.getUniqueId(), now);
            if (hit(hero, victim).damage(damage * mult).knockback(knockback * mult)
                    .direction(heading.clone().add(new Vector(0, 0.25, 0))).execute()) {
                ramSound.play(victim.getLocation(), controller);
                speed *= 0.7;
            }
        }
    }

    /** Botmobile-style thresholded knockback: displaces the mounted bike directly along wall-clamped KB. */
    @Override
    public void onKnockbackTaken(Hero hero, Entity source, Vector knockback) {
        if (ride == null || !ride.isValid()) return;
        if (knockback.length() < knockbackThreshold) return;

        LivingEntity player = hero.getController().getEntity();
        Vector safeKnockback = WallDetection.clampToWalls(
                player.getWorld(), player.getBoundingBox().expand(0.15), knockback);
        ride.moveTo(ride.location().add(safeKnockback));
        if (safeKnockback.getY() > 0) {
            vy = Math.max(vy, safeKnockback.getY() * 0.4);
        }
    }

    @Override
    public void onDeath(Hero hero) {
        super.onDeath(hero);
        dismount(hero, false);
    }

    @Override
    public void onOwnerLost(Hero hero) {
        super.onOwnerLost(hero);
        untrack();
        bikeDisplay = null;
        if (ride != null) {
            RideDisplay r = ride;
            ride = null;
            r.dismountAndRemove(hero);
        }
        hero.getAttributes().removeKnockbackTakenModifier(this);
        hero.getEnergy().unblockRegen(this);
    }
}
