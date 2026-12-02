package me.stolyy.heroes.ability.kit.tinmanator;

import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.mechanics.StatusEffects;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.physics.Interactions;
import me.stolyy.heroes.physics.WallDetection;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.ItemDisplayBuilder;
import me.stolyy.heroes.vfx.effect.ModelRef;
import me.stolyy.heroes.vfx.effect.RideDisplay;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Input;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import me.stolyy.heroes.vfx.effect.AbstractDisplayBuilder;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Motorcycle (TICK passive). Hold Shift and he's on the bike; let go and he's off. It runs on energy:
 * riding drains {@code drain_per_tick} (no regen while riding) and it won't start below
 * {@code mount_min_energy}; run dry and he's thrown off.
 *
 * <p>W throttles up to {@code max_speed} ({@code acceleration} a tick), S brakes, nothing coasts
 * ({@code coast_drag}); steer with the camera. Space hops it ({@code hop_power}) when it's on the
 * ground. It climbs one-block curbs and falls off ledges. Like a weak Botmobile, it rams: anyone it
 * runs into takes {@code damage}/{@code knockback} scaled by speed (once per {@code hit_grace} each).
 * Knockback still hits the bike. Getting off keeps the momentum.
 *
 * <p>Bail Out and the Bike Minigun can put him on it without Shift: then it stays under him until he
 * taps Shift (the Bike Minigun also locks him on and burns no fuel while it lasts).
 */
public class Motorcycle extends BaseAbility {
    private final double maxSpeed, acceleration, brake, coastDrag, gravity, hopPower;
    private final float mountMinEnergy, drainPerTick;
    /** Scales the fuel burned per tick (Overclock runs it leaner). */
    private float drainMult = 1f;

    public void setDrainMultiplier(float mult) {
        drainMult = mult;
    }
    private final double minRamSpeed;
    private final long hitGraceMs;
    private final ModelRef bikeModel;
    private final float bikeScale;
    private final double bikeYawOffset;
    private final double seatHeight;
    private final SoundEffect startSound, engineSound, ramSound, stopSound;

    private @Nullable RideDisplay ride;
    private Vector heading = new Vector(0, 0, 1);
    private double speed;
    private double vy;
    private Vector push = new Vector(); // knockback taken while riding, decaying
    private int age;
    /** Put on the bike by Bail Out / the Bike Minigun: stays on without Shift until he taps Shift. */
    private boolean latched;
    /** The Bike Minigun: the bike stays under him whatever he presses, and burns no fuel. */
    private boolean locked;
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
        this.bikeModel = ModelRef.parse(Configs.requireSection(this.config, "visuals.bike_model"));
        this.bikeScale = (float) Configs.requireDouble(this.config, "bike_scale");
        this.bikeYawOffset = Configs.requireDouble(this.config, "bike_yaw_offset");
        this.seatHeight = Configs.requireDouble(this.config, "seat_height");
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

    float mountMinEnergy() {
        return mountMinEnergy;
    }

    private static boolean holdingShift(LivingEntity self) {
        return self instanceof Player p && Interactions.isRealPlayer(p) && p.getCurrentInput().isSneak();
    }

    /**
     * Bail Out / the Bike Minigun: puts him on the bike right now, already at full speed along his aim.
     * It stays under him without Shift until he taps Shift (then it's back to hold-to-ride). Already
     * riding: nothing changes. False if he can't get on (respawning, in another vehicle).
     */
    boolean forceMount(Hero hero) {
        if (ride != null) return true;
        Controller controller = hero.getController();
        LivingEntity self = controller != null ? controller.getEntity() : null;
        if (!(self instanceof Player) || hero.isRespawning() || self.isInsideVehicle()) return false;
        mount(hero);
        if (ride == null) return false;
        speed = maxSpeed;
        latched = !holdingShift(self);
        return true;
    }

    /** The Bike Minigun: lock him on (no fuel burned). Unlocking leaves him on until he taps Shift. */
    void setLocked(boolean on) {
        locked = on;
        if (!on && ride != null) latched = true;
    }

    /** The heading the model is turned to (the bike model may not be authored facing +Z). */
    Vector modelHeading(Vector dir) {
        return dir.clone().rotateAroundY(Math.toRadians(bikeYawOffset));
    }

    @Override
    protected void onTick(Hero hero) {
        Controller controller = hero.getController();
        LivingEntity self = controller.getEntity();
        boolean holdingShift = holdingShift(self);

        if (ride == null) {
            if (!holdingShift || hero.isRespawning() || hero.status().blocks(StatusEffects.Restriction.ABILITIES)) return;
            if (hero.findAbility(TermMinigun.class).map(TermMinigun::isActive).orElse(false)) return; // planted
            if (self.isInsideVehicle()) return; // already riding something else
            if (hero.getEnergy().getCurrentEnergy() < mountMinEnergy) {
                if (age++ % 20 == 0) controller.sendActionBar(Component.text("Bike's out of fuel", NamedTextColor.RED));
                return;
            }
            mount(hero);
            return;
        }
        if (latched && holdingShift) latched = false; // tapped Shift: back to holding it - let go to get off
        boolean stayOn = holdingShift || latched || locked;
        boolean outOfFuel = !locked && hero.getEnergy().getCurrentEnergy() <= 0;
        if (!stayOn || hero.isRespawning() || !ride.isValid() || outOfFuel) {
            dismount(hero, true);
            return;
        }
        drive(hero, controller, (Player) self);
    }

    private void mount(Hero hero) {
        Controller controller = hero.getController();
        LivingEntity self = controller.getEntity();
        Location at = self.getLocation();
        Vector look = at.getDirection().setY(0);
        if (look.lengthSquared() > 1.0E-6) heading = look.normalize();
        Vector v = self.getVelocity().setY(0);
        speed = Math.min(maxSpeed, v.length());
        vy = 0;
        push = new Vector();
        hitHistory.clear();
        // The ride point is his seat, seat_height above the ground; the model is drawn that much lower.
        ItemDisplay display = ItemDisplayBuilder.create(at.clone().add(0, seatHeight, 0))
                .modelData(bikeModel, hero.getSkin().getId())
                .scale(bikeScale)
                .spawn();
        trackedId = display.getUniqueId();
        TinmanatorListener.trackBike(trackedId); // holding Shift would otherwise dismount him
        ride = RideDisplay.mount(hero, display);
        bikeDisplay = display;
        aimBike();
        hero.getEnergy().blockRegen(this);
        startSound.play(at);
    }

    /** Off the bike - keeping its momentum when {@code carry}. */
    void dismount(Hero hero, boolean carry) {
        if (ride == null) return;
        Controller controller = hero.getController();
        Location at = ride.location();
        untrack();
        RideDisplay r = ride;
        ride = null;
        bikeDisplay = null;
        latched = false;
        locked = false;
        r.dismountAndRemove(hero);
        hero.getEnergy().unblockRegen(this);
        if (controller != null && controller.getEntity() != null && !hero.isRespawning()) {
            WallDetection.unstick(controller);
            if (carry) controller.setVelocity(heading.clone().multiply(speed * 0.9).setY(Math.max(0.15, vy)));
            stopSound.play(at);
        }
        speed = 0;
    }

    private @Nullable UUID trackedId;
    private @Nullable ItemDisplay bikeDisplay;

    /** Turns the model to the heading and sinks it by the seat height so the wheels are on the ground. */
    private void aimBike() {
        if (bikeDisplay == null || !bikeDisplay.isValid()) return;
        bikeDisplay.setInterpolationDelay(0);
        bikeDisplay.setTransformation(new Transformation(
                new Vector3f(0, (float) -seatHeight, 0),
                AbstractDisplayBuilder.calculateRotation(modelHeading(heading)),
                new Vector3f(bikeScale, bikeScale, bikeScale),
                new Quaternionf()));
    }

    /** Where the bike meets the ground (the ride point is his seat above it). */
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
        double boxHeight = 1.8 + seatHeight;

        Vector look = player.getLocation().getDirection().setY(0);
        if (look.lengthSquared() > 1.0E-6) heading = heading.clone().multiply(0.55).add(look.normalize().multiply(0.45)).normalize();

        if (input.isForward()) speed = Math.min(maxSpeed, speed + acceleration);
        else if (input.isBackward()) speed = Math.max(0, speed - brake);
        else speed = Math.max(0, speed * (1 - coastDrag));

        BikePhysics.Step probe = BikePhysics.step(world, at.toVector(), heading, 0, vy, 0, 0.3, boxHeight);
        if (input.isJump() && probe.grounded() && vy <= 0) vy = hopPower;

        // Knockback taken while riding pushes the whole bike.
        Vector extra = push.clone();
        push.multiply(0.8);
        if (push.lengthSquared() < 1.0E-4) push = new Vector();
        if (extra.getY() > 0) vy = Math.max(vy, extra.getY());

        Vector driveDir = heading.clone().multiply(speed).add(extra.clone().setY(0));
        double driveSpeed = driveDir.length();
        Vector driveHeading = driveSpeed > 1.0E-6 ? driveDir.multiply(1.0 / driveSpeed) : heading.clone();
        BikePhysics.Step step = BikePhysics.step(world, at.toVector(), driveHeading, driveSpeed, vy, gravity, 0.3, boxHeight);
        vy = step.vy();
        if (step.blocked() && speed > 0.2) {
            speed *= 0.3; // crashed into a wall
            world.spawnParticle(Particle.CRIT, at.clone().add(heading).add(0, 0.6, 0), 8, 0.2, 0.2, 0.2, 0.2);
        }
        Location next = step.pos().toLocation(world);
        ride.moveTo(next.clone().add(0, seatHeight, 0));
        aimBike();
        controller.setFallDistance(0);

        if (!locked) hero.getEnergy().changeEnergy(-drainPerTick * drainMult);
        if (speed > 0.15 && age % 2 == 0) {
            world.spawnParticle(Particle.SMOKE, next.clone().subtract(heading.clone().multiply(1.1)).add(0, 0.3, 0), 1, 0.05, 0.05, 0.05, 0.01);
        }
        if (age % 10 == 0) engineSound.play(next);

        // Ramming.
        if (speed < minRamSpeed) return;
        long now = System.currentTimeMillis();
        LivingEntity self = controller.getEntity();
        for (LivingEntity victim : Hitbox.sphere(next.clone().add(0, 0.9, 0).add(heading.clone().multiply(0.6)), radius)
                .exclude(self).excludeTeammates(self).get()) {
            if (hero.findAbility(ThroatGrab.class).map(g -> g.isHolding(victim)).orElse(false)) continue; // the one he's holding up
            Long last = hitHistory.get(victim.getUniqueId());
            if (last != null && now - last < hitGraceMs) continue;
            hitHistory.put(victim.getUniqueId(), now);
            double mult = Math.min(1.0, speed / maxSpeed);
            hit(hero, victim).damage(damage * mult).knockback(knockback * mult).direction(heading.clone().add(new Vector(0, 0.25, 0))).execute();
            ramSound.play(victim.getLocation(), controller);
            speed *= 0.7;
        }
    }

    @Override
    public void onKnockbackTaken(Hero hero, Entity source, Vector knockback) {
        if (ride != null) push.add(knockback);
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
        latched = false;
        locked = false;
        if (ride != null) {
            RideDisplay r = ride;
            ride = null;
            r.dismountAndRemove(hero);
        }
        hero.getEnergy().unblockRegen(this);
    }
}
