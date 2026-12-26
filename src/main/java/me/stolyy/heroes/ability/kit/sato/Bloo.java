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
import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

/**
 * Sato's primary ({@code type: bloo}): a large guided orb that continuously pulls nearby enemies
 * toward its center (stronger closer to center, additive onto measured velocity, weight-reduced,
 * capped by {@code max_pull_speed}) while it hits them.
 */
public class Bloo extends SatoColourOrb {
    private final int recastReleaseTicks;
    private final double pullRadius;
    private final double pullStrengthCentre;
    private final double pullStrengthEdge;
    private final double maxPullSpeed;
    private final int pullIntervalTicks;
    private final double pullWeightScale;

    // The client only reports right-click as a packet every 4 ticks while it is held, and a late
    // packet looks like a short release. A press is fresh once the button has read as up this long.
    private int ticksSinceUse;

    public Bloo(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.recastReleaseTicks = Configs.requireInt(this.config, "recast_release_ticks");
        if (this.recastReleaseTicks < 1) {
            throw new IllegalStateException("Bloo recast_release_ticks must be >= 1, got " + recastReleaseTicks);
        }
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
    protected boolean firesDuringUltimate() { return true; }

    @Override
    protected boolean isFreshPress(Hero hero) { return ticksSinceUse >= recastReleaseTicks; }

    @Override
    protected void onPressUsed() { ticksSinceUse = 0; }

    @Override
    protected void onProjectileTick(Hero hero) {
        ticksSinceUse = hero.getController().isUseHeld() ? 0 : ticksSinceUse + 1;
    }

    /** The primary's action bar line, which Sato uses for all of his orbs. */
    @Override
    public Component getActionBar(Hero hero) {
        return SatoOrbBar.render(hero);
    }

    @Override
    protected void onOrbPostMove(Hero hero, OrbInstance orb) {
        if (orb.ticksAlive() % pullIntervalTicks != 0) return;
        applyPullField(hero, orb);
    }

    private void applyPullField(Hero hero, OrbInstance orb) {
        LivingEntity self = hero.getController().getEntity();
        Location center = orb.getLocation();
        World world = center.getWorld();
        if (self == null || world == null) return;

        Vector centerVec = center.toVector();
        BoundingBox box = BoundingBox.of(center, pullRadius, pullRadius, pullRadius);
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
            if (dist > pullRadius || dist < 1e-4) continue;

            Vector dir = toCenter.multiply(1.0 / dist);
            double closeness = 1.0 - (dist / pullRadius);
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
}
