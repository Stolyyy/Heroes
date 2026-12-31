package me.stolyy.heroes.ability.kit.gravyjones;

import me.stolyy.heroes.ability.AbilityType;
import me.stolyy.heroes.ability.template.Projectile;
import me.stolyy.heroes.game.GameManager;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.mechanics.StatusEffects;
import me.stolyy.heroes.physics.ExplosionBoost;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.VisualEffect;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;

/**
 * An exploding cannonball ({@code type: cannonshot}): a {@link Projectile} with an {@code aoe:} blast that also
 * launches Jones himself when it goes off within {@code self_boost.radius} of him, without hurting him. Used as
 * GravyJones1's primary and as the shot of his {@link DeckCannon}.
 */
public class CannonShot extends Projectile {
    private final double boostRadius;
    private final double boostMinVelocity;
    private final double boostMaxVelocity;
    private final double muzzleDistance;
    private final VisualEffect muzzleVisual;

    public CannonShot(ConfigurationSection config, HeroSkin skin) {
        this(config, skin, null);
    }

    CannonShot(ConfigurationSection config, HeroSkin skin, @Nullable AbilityType explicitType) {
        super(config, skin, explicitType);
        this.boostRadius = Configs.requireDouble(this.config, "self_boost.radius");
        this.boostMinVelocity = Configs.requireDouble(this.config, "self_boost.min_velocity");
        this.boostMaxVelocity = Configs.requireDouble(this.config, "self_boost.max_velocity");
        this.muzzleDistance = Configs.requireDouble(this.config, "visuals.muzzle_distance");
        this.muzzleVisual = new VisualEffect(Configs.requireSection(this.config, "visuals.muzzle_visual"));
    }

    @Override
    protected void fireSingleShot(Hero hero) {
        super.fireSingleShot(hero);
        Location eye = hero.getController().getEyeLocation();
        Vector aim = eye.getDirection();
        Location muzzle = eye.add(aim.clone().multiply(muzzleDistance));
        if (PracticeManager.isWithinPracticeBounds(hero, muzzle)) muzzleVisual.play(muzzle, aim);
    }

    @Override
    protected void onImpact(Hero hero, Location location, @Nullable LivingEntity victim, ImpactCause cause) {
        if (hero.isRespawning() || hero.isEliminated()) return;
        LivingEntity self = hero.getController().getEntity();
        if (StatusEffects.isHeld(self) || !self.getWorld().equals(location.getWorld())) return;
        if (GameManager.isOutsideInnerBounds(hero, location)) return;
        if (!PracticeManager.isWithinPracticeBounds(hero, location)) return;
        if (self.getLocation().distance(location) > boostRadius) return;
        ExplosionBoost.launch(location, self, boostRadius, boostMinVelocity, boostMaxVelocity);
    }

    /** Where a shot fired right now would meet a block, or null when nothing is in its way. */
    @Nullable Location landingPoint(Hero hero) {
        Location at = getStartLocation(hero);
        Vector velocity = at.getDirection().multiply(speed).add(new Vector(0, launchLift, 0));
        for (double flown = 0; flown < range; flown += speed) {
            if (!PracticeManager.isWithinPracticeBounds(hero, at)) return null;
            velocity.setY(velocity.getY() - gravity / 2);
            RayTraceResult wall = at.getWorld().rayTraceBlocks(at, velocity, velocity.length(), FluidCollisionMode.NEVER, true);
            if (wall != null) return wall.getHitPosition().toLocation(at.getWorld());
            at.add(velocity);
            velocity.setY(velocity.getY() - gravity / 2);
        }
        return null;
    }
}
