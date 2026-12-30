package me.stolyy.heroes.ability.kit.charkole;

import me.stolyy.heroes.ability.template.Dash;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.mechanics.StatusEffects;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.physics.WallDetection;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import me.stolyy.heroes.vfx.effect.VisualEffect;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.Vector;

/**
 * Charkole's passive ({@code type: flamedash}, {@code activation: SNEAK}): straight-line flame dash
 * with pitch divided by {@code pitch_divisor} and clamped to {@code ±max_pitch_deg}, early detonation on second Sneak press,
 * detonation against walls, and a distance-scaled end explosion. A movement-blocking status, or knockback
 * from {@code interrupt_grace_ticks} on, makes it fizzle: smoke and a sound instead of the explosion.
 */
public class FlameDash extends Dash {
    private static final int ACCELERATION_TICKS = 2;

    private final double pitchDivisor;
    private final double maxPitchDeg;
    private final int interruptGraceTicks;
    private final double wallStallSpeed;

    private final double explosionRadius;
    private final double minDamage;
    private final double maxDamage;
    private final double minKnockback;
    private final double maxKnockback;
    private final boolean explosionPiercesWalls;
    private final SoundEffect explosionCenterSound;
    private final VisualEffect explosionCenterVisual;
    private final SoundEffect explosionHitSound;
    private final VisualEffect explosionHitVisual;

    private final SoundEffect fizzleSound;
    private final VisualEffect fizzleVisual;

    private Location dashStartLoc;
    private Vector activeVelocity;
    private int dashTicks = 0;
    private boolean fizzled = false;

    public FlameDash(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.pitchDivisor = Configs.requireDouble(this.config, "pitch_divisor");
        this.maxPitchDeg = Configs.requireDouble(this.config, "max_pitch_deg");
        this.interruptGraceTicks = Configs.requireInt(this.config, "interrupt_grace_ticks");
        this.wallStallSpeed = Configs.requireDouble(this.config, "wall_stall_speed");
        if (this.pitchDivisor <= 0) {
            throw new IllegalStateException("FlameDash pitch_divisor must be > 0, got " + pitchDivisor);
        }

        ConfigurationSection exp = Configs.requireSection(this.config, "explosion");
        this.explosionRadius = Configs.requireDouble(exp, "radius");
        this.minDamage = Configs.requireDouble(exp, "min_damage");
        this.maxDamage = Configs.requireDouble(exp, "max_damage");
        this.minKnockback = Configs.requireDouble(exp, "min_knockback");
        this.maxKnockback = Configs.requireDouble(exp, "max_knockback");
        this.explosionPiercesWalls = Configs.orTemplateBoolean(exp, "pierces_walls", "aoe.pierces_walls");
        this.explosionCenterSound = SoundEffect.optional(exp, "center_sound");
        this.explosionCenterVisual = VisualEffect.optional(exp, "center_visual");
        this.explosionHitSound = SoundEffect.optional(exp, "hit_sound");
        this.explosionHitVisual = VisualEffect.optional(exp, "hit_visual");

        this.fizzleSound = SoundEffect.optional(this.config, "visuals.fizzle_sound");
        this.fizzleVisual = VisualEffect.optional(this.config, "visuals.fizzle_visual");
    }

    @Override
    protected Vector dashDirection(Hero hero) {
        // Bukkit pitch is negative looking up, positive looking down; Location.setPitch preserves sign.
        Location loc = hero.getController().getLocation().clone();
        double clampedPitch = Math.max(-maxPitchDeg, Math.min(maxPitchDeg, loc.getPitch() / pitchDivisor));
        loc.setPitch((float) clampedPitch);
        Vector dir = loc.getDirection().normalize();
        this.activeVelocity = dir.clone().multiply(dashSpeed());
        return dir;
    }

    @Override
    public void perform(Hero hero) {
        this.dashStartLoc = hero.getController().getLocation().clone();
        this.dashTicks = 0;
        this.fizzled = false;
        super.perform(hero);
    }

    @Override
    protected boolean canRecast(Hero hero) {
        return currentDash != null;
    }

    @Override
    protected boolean tryRecast(Hero hero) {
        if (currentDash == null) return false;
        Vector exitVel = dashDirectionForExit();
        currentDash.cleanup();
        currentDash = null;
        if (exitVel != null) {
            hero.getController().setVelocity(exitVel);
        }
        detonateEnd(hero);
        return true;
    }

    private Vector dashDirectionForExit() {
        if (activeVelocity == null) return null;
        return activeVelocity.clone().multiply(exitVelocityFactor);
    }

    @Override
    protected void onHit(Hero hero, LivingEntity victim, Vector dashDir) {
        // Flame Dash deals no body-contact hits; only the end explosion hits.
    }

    @Override
    protected boolean shouldEndDash(Hero hero) {
        if (currentDash == null) return false;
        dashTicks++;

        if (hero.isRespawning() || hero.isEliminated()
                || hero.status().blocks(StatusEffects.Restriction.MOVE)) {
            fizzled = true;
            return true;
        }

        return stalledAtWall(hero);
    }

    /**
     * Standing still is not enough: a laggy client moves a few ticks late, and a hit stops him for one. The dash only
     * ends when a wall leaves him nowhere to go.
     */
    private boolean stalledAtWall(Hero hero) {
        if (dashTicks <= ACCELERATION_TICKS || hero.getMeasuredVelocity().length() >= wallStallSpeed) return false;
        Vector room = WallDetection.clampToWalls(hero.getController().getLocation().getWorld(),
                hero.getController().getBoundingBox(), activeVelocity);
        return room.length() < wallStallSpeed;
    }

    @Override
    protected void onDashEnd(Hero hero) {
        if (fizzled) {
            playFizzleFeedback(hero);
            return;
        }
        detonateEnd(hero);
    }

    @Override
    public void onKnockbackTaken(Hero hero, Entity source, Vector knockback) {
        if (currentDash != null && knockback != null && knockback.lengthSquared() > 1e-6
                && dashTicks >= interruptGraceTicks) {
            fizzleInterrupt(hero);
        }
    }

    private void fizzleInterrupt(Hero hero) {
        fizzled = true;
        if (currentDash != null) {
            currentDash.cleanup();
            currentDash = null;
        }
        playFizzleFeedback(hero);
    }

    private void playFizzleFeedback(Hero hero) {
        if (hero.getController() == null || hero.getController().getLocation() == null) return;
        Location loc = hero.getController().getLocation();
        fizzleSound.play(loc, hero.getController());
        fizzleVisual.play(loc, hero.getSkin().getId());
    }

    private void detonateEnd(Hero hero) {
        if (hero.getController() == null || hero.getController().getEntity() == null) return;
        Location center = hero.getController().getCenter();
        Location endLoc = hero.getController().getLocation();
        if (center == null || endLoc == null) return;
        if (!PracticeManager.isWithinPracticeBounds(hero, center)) return;

        double maxExpectedDist = Math.max(0.1, dashSpeed() * Math.max(1, ticks));
        double travelled = (dashStartLoc != null && dashStartLoc.getWorld().equals(endLoc.getWorld()))
                ? dashStartLoc.distance(endLoc)
                : 0.0;
        double fraction = Math.max(0.0, Math.min(1.0, travelled / maxExpectedDist));
        double finalDmg = minDamage + (maxDamage - minDamage) * fraction;
        double finalKb = minKnockback + (maxKnockback - minKnockback) * fraction;

        explosionCenterSound.play(center, hero.getController());
        explosionCenterVisual.play(center, hero.getSkin().getId());

        LivingEntity self = hero.getController().getEntity();
        Hitbox.sphere(center, explosionRadius)
                .exclude(self)
                .excludeTeammates(self)
                .filter(v -> PracticeManager.isWithinPracticeBounds(hero, v.getLocation()))
                .checkWalls(!explosionPiercesWalls)
                .pierce(true)
                .onHit(victim -> {
                    explosionHitSound.play(victim.getEyeLocation(), hero.getController());
                    explosionHitVisual.play(victim.getEyeLocation());
                    hit(hero, victim)
                            .damage(finalDmg)
                            .knockback(finalKb)
                            .fromLocation(center)
                            .execute();
                })
                .check();
    }
}
