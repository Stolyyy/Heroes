package me.stolyy.heroes.ability.kit.sato;

import me.stolyy.heroes.game.Game;
import me.stolyy.heroes.game.GameManager;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.game.SpawnProtection;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.HeroManager;
import me.stolyy.heroes.hero.mechanics.StatusEffects;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.physics.Interactions;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

import java.util.IdentityHashMap;
import java.util.Map;

/**
 * Sato's primary ({@code type: bloo}): a large guided orb that continuously pulls nearby enemies
 * toward its center (stronger closer to center, additive onto measured velocity, weight-reduced,
 * capped by {@code max_pull_speed}) and deals zero-knockback multi-hits. A fresh right-click
 * while on cooldown and still guiding the orb speeds it up by {@code boost_multiplier} for the
 * rest of its flight, up to {@code max_boosts} times per orb; a held button is not a fresh click.
 */
public class Bloo extends SatoOrbAbility {
    private final double boostMultiplier;
    private final int maxBoosts;
    private final SoundEffect boostSound;
    private final double pullRadius;
    private final double pullStrengthCentre;
    private final double pullStrengthEdge;
    private final double maxPullSpeed;
    private final int pullIntervalTicks;
    private final double pullWeightScale;

    private final Map<OrbInstance, Integer> boostsByOrb = new IdentityHashMap<>();
    // A boost needs a fresh click: the button has to come up after the launch (or the last boost)
    // first, otherwise holding right-click would boost on the very next held-fire sample.
    private boolean useReleased = false;

    public Bloo(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.boostMultiplier = Configs.requireDouble(this.config, "boost_multiplier");
        this.maxBoosts = Configs.requireInt(this.config, "max_boosts");
        if (this.maxBoosts < 0) {
            throw new IllegalStateException("Bloo max_boosts must be >= 0, got " + maxBoosts);
        }
        this.boostSound = SoundEffect.optional(this.config, "visuals.boost_sound");
        this.pullRadius = Configs.requireDouble(this.config, "pull_radius");
        this.pullStrengthCentre = Configs.requireDouble(this.config, "pull_strength_centre");
        this.pullStrengthEdge = Configs.requireDouble(this.config, "pull_strength_edge");
        this.maxPullSpeed = Configs.requireDouble(this.config, "max_pull_speed");
        this.pullIntervalTicks = Configs.requireInt(this.config, "pull_interval_ticks");
        this.pullWeightScale = Configs.requireDouble(this.config, "pull_weight_scale");
        if (this.pullIntervalTicks <= 0) {
            throw new IllegalStateException("Bloo pull_interval_ticks must be > 0, got " + pullIntervalTicks);
        }
    }

    @Override
    protected double speedMultiplierFor(Hero hero, OrbInstance orb) {
        return Math.pow(boostMultiplier, boostsByOrb.getOrDefault(orb, 0));
    }

    @Override
    protected boolean canRecast(Hero hero) {
        if (!deferCooldown && cooldown.isReady((int) hero.getEnergy().getCurrentEnergy())) return false;
        OrbInstance orb = guidedOrb();
        return orb != null && useReleased && boostsByOrb.getOrDefault(orb, 0) < maxBoosts;
    }

    @Override
    protected boolean tryRecast(Hero hero) {
        OrbInstance orb = guidedOrb();
        if (orb == null) return false;
        boostsByOrb.merge(orb, 1, Integer::sum);
        useReleased = false;
        boostSound.play(orb.getLocation(), hero.getController());
        return true;
    }

    @Override
    protected void onOrbSpawned(Hero hero, OrbInstance orb) {
        super.onOrbSpawned(hero, orb);
        boostsByOrb.put(orb, 0);
        useReleased = false;
    }

    @Override
    protected void onOrbEnded(Hero hero, OrbInstance orb) {
        super.onOrbEnded(hero, orb);
        boostsByOrb.remove(orb);
    }

    @Override
    protected void onOrbPostMove(Hero hero, OrbInstance orb) {
        if (orb.isGuided() && !hero.getController().isUseHeld()) useReleased = true;
        if (orb.ticksAlive() % pullIntervalTicks != 0) return;
        applyPullField(hero, orb);
    }

    private void applyPullField(Hero hero, OrbInstance orb) {
        LivingEntity self = hero.getController().getEntity();
        Location center = orb.getLocation();
        World world = center.getWorld();
        if (self == null || world == null) return;

        // Scale the pull radius proportionally if Four Eyes enlarged the orb at spawn.
        double effectivePullRadius = radius > 0
                ? pullRadius * (orb.effectiveRadius() / radius)
                : pullRadius;
        if (effectivePullRadius <= 0) return;

        Vector centerVec = center.toVector();
        BoundingBox box = BoundingBox.of(center, effectivePullRadius, effectivePullRadius, effectivePullRadius);
        for (Entity entity : world.getNearbyEntities(box)) {
            if (!(entity instanceof LivingEntity victim)) continue;
            if (victim.getUniqueId().equals(self.getUniqueId())) continue;
            if (!Hitbox.isAlive(victim)) continue;
            if (!GameManager.canTarget(self, victim)) continue;
            if (SpawnProtection.isProtected(victim)) continue;
            if (!PracticeManager.isWithinPracticeBounds(hero, victim.getLocation())) continue;
            if (StatusEffects.isHeld(victim)) continue;

            Vector victimCenter = victim.getBoundingBox().getCenter();
            Vector toCenter = centerVec.clone().subtract(victimCenter);
            double dist = toCenter.length();
            if (dist > effectivePullRadius || dist < 1e-4) continue;

            Vector dir = toCenter.multiply(1.0 / dist);
            double closeness = 1.0 - (dist / effectivePullRadius);
            double rawStrength = pullStrengthEdge + (pullStrengthCentre - pullStrengthEdge) * closeness;

            Hero victimHero = HeroManager.getHero(victim);
            double weight = victimHero != null
                    ? victimHero.getAttributes().getWeight()
                    : PracticeManager.DUMMY_WEIGHT;
            double weightDivisor = Math.max(0.1, 1.0 + pullWeightScale * (weight - 1.0));
            double pullMag = rawStrength / weightDivisor;
            if (pullMag <= 0) continue;

            // Real players use measured movement so adding velocity never overwrites player motion.
            Vector currentVel = victimHero != null ? victimHero.getMeasuredVelocity() : victim.getVelocity();
            Vector nextVel = currentVel.clone().add(dir.clone().multiply(pullMag));

            // Ceiling on resulting inward speed so targets are not slung through the far side.
            double currentAlong = currentVel.dot(dir);
            double nextAlong = nextVel.dot(dir);
            double speedCap = Math.max(maxPullSpeed, currentAlong);
            if (nextAlong > speedCap) {
                nextVel.add(dir.clone().multiply(speedCap - nextAlong));
            }

            if (nextVel.distanceSquared(currentVel) > 1e-12) {
                Interactions.applyVelocity(victim, nextVel);
            }

            Game victimGame = GameManager.getEntityGame(victim.getUniqueId());
            if (victimGame != null) {
                victimGame.credit().recordHit(victim.getUniqueId(), self.getUniqueId(), getName());
            }
        }
    }

    @Override
    protected boolean applyOrbHit(Hero hero, LivingEntity victim, OrbInstance orb) {
        boolean accepted = hit(hero, victim)
                .damage(calcDamage(hero, victim))
                .knockback(0.0)
                .execute();
        if (accepted) {
            hitSound.play(victim.getEyeLocation(), hero.getController());
            hitVisual.play(victim.getEyeLocation());
            applyHitStatus(hero, victim);
        }
        return accepted;
    }
}
