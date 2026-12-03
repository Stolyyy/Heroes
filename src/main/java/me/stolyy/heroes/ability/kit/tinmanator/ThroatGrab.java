package me.stolyy.heroes.ability.kit.tinmanator;

import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.game.GameManager;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.game.SpawnProtection;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.mechanics.StatusEffects;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.physics.Interactions;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.AbstractDisplayBuilder;
import me.stolyy.heroes.vfx.effect.DisplayTags;
import me.stolyy.heroes.vfx.effect.ItemDisplayBuilder;
import me.stolyy.heroes.vfx.effect.ModelRef;
import me.stolyy.heroes.vfx.effect.ParticleBuilder;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;

/**
 * Throat Grab (SECONDARY, {@code cooldown_starts: RESOLVE}). Shoves a fist forward along aim;
 * catching an enemy deals grab damage and holds them suspended in front of Tinmanator while
 * granting him {@code damage_taken_mult}. A miss retracts the fist and applies {@code miss_cooldown}.
 */
public class ThroatGrab extends BaseAbility {
    private enum State { NONE, REACH, HOLD, RETRACT }

    private static final ParticleBuilder WALL_CRIT = ParticleBuilder.of(Particle.CRIT)
            .count(6).offset(0.1, 0.1, 0.1).extra(0.15);
    private static final ParticleBuilder GRAB_CRIT = ParticleBuilder.of(Particle.CRIT)
            .count(12).offset(0.25, 0.25, 0.25).extra(0.3);
    private static final ParticleBuilder HOLD_SPARK = ParticleBuilder.of(Particle.ELECTRIC_SPARK)
            .count(2).offset(0.15, 0.1, 0.15).extra(0.02);

    private final double reach, grabRadius, holdDistance, holdHeight, damageTakenMult;
    private final int reachTicks, holdTicks, retractTicks;
    private final ModelRef fistModel;
    private final float fistScale;
    private final StatusEffects.Spec holdStatus;
    private final SoundEffect shoveSound, grabSound, releaseSound;

    private State state = State.NONE;
    private int age;
    private @Nullable ItemDisplay fist;
    private @Nullable LivingEntity victim;
    private @Nullable Location retractFrom;

    public ThroatGrab(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.reach = Configs.requireDouble(this.config, "reach");
        this.reachTicks = Math.max(1, (int) Math.round(Configs.requireDouble(this.config, "reach_time") * 20));
        this.grabRadius = Configs.requireDouble(this.config, "grab_radius");
        this.holdTicks = Math.max(1, (int) Math.round(Configs.requireDouble(this.config, "hold_time") * 20));
        this.holdDistance = Configs.requireDouble(this.config, "hold_distance");
        this.holdHeight = Configs.requireDouble(this.config, "hold_height");
        this.damageTakenMult = Configs.requireDouble(this.config, "damage_taken_mult");
        this.retractTicks = Math.max(1, (int) Math.round(Configs.requireDouble(this.config, "retract_time") * 20));
        this.fistModel = ModelRef.parse(Configs.requireSection(this.config, "visuals.fist_model"));
        this.fistScale = (float) Configs.requireDouble(this.config, "fist_scale");
        this.holdStatus = StatusEffects.Spec.fromConfigIndefinite(this.config, "status");
        this.shoveSound = SoundEffect.optional(this.config, "visuals.shove_sound");
        this.grabSound = SoundEffect.optional(this.config, "visuals.grab_sound");
        this.releaseSound = SoundEffect.optional(this.config, "visuals.release_sound");
    }

    /** True while {@code e} is the one currently held up by the throat. */
    boolean isHolding(LivingEntity e) {
        return state == State.HOLD && victim != null && victim.equals(e);
    }

    @Override
    protected boolean canUse(Hero hero) {
        return state == State.NONE;
    }

    @Override
    public void perform(Hero hero) {
        Controller c = hero.getController();
        Location eye = c.getEyeLocation();
        Vector look = eye.getDirection().normalize();
        removeFist();
        fist = ItemDisplayBuilder.create(hand(eye, look))
                .tag(DisplayTags.VFX_DISPLAY)
                .modelData(fistModel, hero.getSkin().getId())
                .scale(fistScale)
                .teleportDuration(1)
                .interpolationDuration(1)
                .oriented(knuckles(look), 0)
                .spawn();
        state = State.REACH;
        age = 0;
        victim = null;
        shoveSound.play(eye);
    }

    private static Location hand(Location eye, Vector look) {
        Vector right = new Vector(-look.getZ(), 0, look.getX());
        if (right.lengthSquared() < 1.0E-6) right = new Vector(1, 0, 0);
        return eye.clone().add(look.clone().multiply(0.4)).add(right.normalize().multiply(0.35)).add(0, -0.35, 0);
    }

    private static Vector flatForward(Location eye) {
        Vector flat = eye.getDirection().setY(0);
        if (flat.lengthSquared() > 1.0E-6) return flat.normalize();
        double yaw = Math.toRadians(eye.getYaw());
        return new Vector(-Math.sin(yaw), 0, Math.cos(yaw));
    }

    @Override
    protected void onTick(Hero hero) {
        if (state == State.NONE) return;
        Controller c = hero.getController();
        LivingEntity self = c != null ? c.getEntity() : null;
        if (self == null || hero.isRespawning()) {
            endNow(hero);
            return;
        }
        age++;
        Location eye = c.getEyeLocation();
        Vector look = eye.getDirection().normalize();
        switch (state) {
            case REACH -> tickReach(hero, c, self, eye, look);
            case HOLD -> tickHold(hero, c, self, eye);
            case RETRACT -> tickRetract(eye, look);
            default -> { }
        }
    }

    private void tickReach(Hero hero, Controller c, LivingEntity self, Location eye, Vector look) {
        World world = eye.getWorld();
        double t = Math.min(1.0, age / (double) reachTicks);
        double maxReach = PracticeManager.clampPracticeRange(hero, eye, look, reach);
        double targetDist = Math.min(reach * t, maxReach);
        RayTraceResult wall = targetDist > 0.0
                ? world.rayTraceBlocks(eye, look, Math.max(0.1, targetDist), FluidCollisionMode.NEVER, true)
                : null;
        double dist = wall != null ? Math.max(0.3, wall.getHitPosition().distance(eye.toVector()) - 0.2) : targetDist;
        Location tip = eye.clone().add(look.clone().multiply(dist));
        Location from = hand(eye, look);
        Location fistAt = from.clone().add(tip.toVector().subtract(from.toVector()).multiply(t));
        if (fist != null && fist.isValid()) AbstractDisplayBuilder.follow(fist, fistAt, knuckles(look), 0);

        LivingEntity caught = null;
        double best = Double.MAX_VALUE;
        if (PracticeManager.isWithinPracticeBounds(hero, tip)) {
            for (LivingEntity e : Hitbox.sphere(tip, grabRadius)
                    .exclude(self)
                    .excludeTeammates(self)
                    .filter(v -> PracticeManager.isWithinPracticeBounds(hero, v.getLocation()))
                    .checkWalls(true)
                    .get()) {
                if (!grabbable(self, e)) continue;
                double d = e.getLocation().distanceSquared(tip);
                if (d < best) {
                    best = d;
                    caught = e;
                }
            }
        }
        if (caught != null) {
            grab(hero, c, caught, fistAt);
            return;
        }
        boolean hitArenaEdge = maxReach < reach && reach * t >= maxReach;
        if (wall != null || hitArenaEdge || age >= reachTicks) {
            if (wall != null) WALL_CRIT.spawn(tip);
            startRetract(fistAt);
            resolveMissCooldown();
        }
    }

    private static boolean grabbable(LivingEntity self, LivingEntity e) {
        return e.isValid() && !e.isDead() && !e.isInsideVehicle()
                && GameManager.canTarget(self, e) && !SpawnProtection.isProtected(e) && !StatusEffects.isHeld(e);
    }

    private void grab(Hero hero, Controller c, LivingEntity target, Location fistAt) {
        if (!hit(hero, target).damage(damage).knockback(0).execute()) {
            startRetract(fistAt);
            resolveMissCooldown();
            return;
        }
        Location throat = target.getLocation().add(0, target.getHeight() * 0.8, 0);
        grabSound.play(throat, c);
        GRAB_CRIT.spawn(throat);
        resolveCooldown(hero);
        if (!Hitbox.isAlive(target)) {
            startRetract(fistAt);
            return;
        }
        victim = target;
        state = State.HOLD;
        age = 0;
        StatusEffects.applyTo(target, holdStatus, this, hero, null);
        hero.getAttributes().addDamageTakenMultiplier(this, damageTakenMult);
    }

    private void tickHold(Hero hero, Controller c, LivingEntity self, Location eye) {
        LivingEntity v = victim;
        if (v == null || !Hitbox.isAlive(v) || v.isInsideVehicle() || age > holdTicks
                || v.getWorld() != self.getWorld() || v.getLocation().distanceSquared(self.getLocation()) > 64
                || !GameManager.canTarget(self, v)
                || !PracticeManager.isWithinPracticeBounds(hero, v.getLocation())) {
            release(hero, c);
            return;
        }
        Vector forward = flatForward(eye);
        Vector hold = eye.toVector().add(forward.clone().multiply(holdDistance)).add(new Vector(0, holdHeight, 0));
        Vector mid = v.getLocation().toVector().add(new Vector(0, v.getHeight() * 0.5, 0));
        Interactions.applyVelocity(v, hold.subtract(mid).multiply(0.55));
        v.setFallDistance(0);

        Location throat = v.getLocation().add(0, v.getHeight() * 0.8, 0);
        Vector toThroat = throat.toVector().subtract(eye.toVector());
        if (toThroat.lengthSquared() < 1.0E-6) toThroat = forward.clone();
        toThroat.normalize();
        if (fist != null && fist.isValid()) {
            AbstractDisplayBuilder.follow(fist, throat.clone().subtract(toThroat.clone().multiply(0.35)), knuckles(toThroat), 0);
        }
        if (age % 5 == 0) HOLD_SPARK.spawn(throat);
        c.sendActionBar(Component.text(String.format("Holding - %.1fs", Math.max(0, holdTicks - age) / 20.0), NamedTextColor.RED));
    }

    private void release(Hero hero, Controller c) {
        StatusEffects.removeAllFrom(this);
        hero.getAttributes().removeDamageTakenModifier(this);
        LivingEntity v = victim;
        victim = null;
        if (v != null && v.isValid()) releaseSound.play(v.getLocation(), c);
        startRetract(fist != null && fist.isValid() ? fist.getLocation() : c.getEyeLocation());
    }

    private void startRetract(Location from) {
        state = State.RETRACT;
        age = 0;
        retractFrom = from.clone();
    }

    private void tickRetract(Location eye, Vector look) {
        if (fist == null || !fist.isValid() || retractFrom == null || age >= retractTicks) {
            removeFist();
            state = State.NONE;
            return;
        }
        double t = age / (double) retractTicks;
        Location to = hand(eye, look);
        Location at = retractFrom.clone().add(to.toVector().subtract(retractFrom.toVector()).multiply(t));
        AbstractDisplayBuilder.follow(fist, at, knuckles(look), 0);
    }

    /** The fist model is authored facing backwards relative to aim; flip it so the knuckles lead. */
    private static Vector knuckles(Vector aim) {
        return aim.clone().multiply(-1);
    }

    private void removeFist() {
        if (fist != null && fist.isValid()) fist.remove();
        fist = null;
    }

    private void endNow(Hero hero) {
        if (state == State.REACH) {
            cancelDeferredCooldown();
        }
        StatusEffects.removeAllFrom(this);
        hero.getAttributes().removeDamageTakenModifier(this);
        victim = null;
        removeFist();
        state = State.NONE;
    }

    @Override
    public void onDeath(Hero hero) {
        super.onDeath(hero);
        endNow(hero);
    }

    @Override
    public void onOwnerLost(Hero hero) {
        super.onOwnerLost(hero);
        endNow(hero);
    }
}
