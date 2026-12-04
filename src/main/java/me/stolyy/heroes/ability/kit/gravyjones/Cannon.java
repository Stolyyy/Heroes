package me.stolyy.heroes.ability.kit.gravyjones;

import me.stolyy.heroes.ability.template.Projectile;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import me.stolyy.heroes.vfx.effect.VisualEffect;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;

/**
 * Cannon (PRIMARY). Fires a heavy cannonball with strong drop. The first thing it reaches stops
 * it: a powder keg takes {@code keg_damage} (detonating flying kegs for full blast), an enemy
 * takes {@code damage}/{@code knockback}, and a wall stops it with an impact burst.
 */
public class Cannon extends Projectile {
    private static final double MUZZLE_OFFSET = 0.9;
    private static final double KEG_SCAN_STEP = 0.4;

    private final int kegDamage;
    private final double kegHitRadius;
    private final SoundEffect impactSound;
    private final VisualEffect impactVisual;

    private PowderKegs kegs;

    public Cannon(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.kegDamage = Configs.requireInt(this.config, "keg_damage");
        this.kegHitRadius = Configs.requireDouble(this.config, "keg_hit_radius");
        this.impactSound = SoundEffect.optional(this.config, "visuals.impact_sound");
        this.impactVisual = VisualEffect.optional(this.config, "visuals.impact_visual");
    }

    private PowderKegs kegs(Hero hero) {
        if (kegs == null) kegs = hero.requireAbility(PowderKegs.class);
        return kegs;
    }

    @Override
    protected Location getStartLocation(Hero hero) {
        Location eye = hero.getController().getEyeLocation();
        Vector dir = eye.getDirection();
        if (dir.lengthSquared() < 1.0E-9) return eye;
        dir.normalize();
        RayTraceResult wall = eye.getWorld().rayTraceBlocks(eye, dir, MUZZLE_OFFSET, FluidCollisionMode.NEVER, true);
        if (wall != null) {
            double dist = Math.max(0.0, wall.getHitPosition().distance(eye.toVector()) - 0.1);
            return eye.add(dir.multiply(dist));
        }
        return eye.add(dir.multiply(MUZZLE_OFFSET));
    }

    @Override
    protected void fireSingleShot(Hero hero) {
        Location eye = hero.getController().getEyeLocation();
        super.fireSingleShot(hero);
        if (!PracticeManager.isWithinPracticeBounds(hero, eye)) return;
        Vector dir = eye.getDirection();
        if (dir.lengthSquared() >= 1.0E-9) {
            Location muzzle = eye.clone().add(dir.normalize().multiply(1.2));
            if (PracticeManager.isWithinPracticeBounds(hero, muzzle)) {
                eye.getWorld().spawnParticle(Particle.LARGE_SMOKE, muzzle, 6, 0.15, 0.15, 0.15, 0.03);
            }
        }
    }

    @Override
    protected ProjectileInstance createInstance(Hero hero, Location start, ShotParams shot) {
        return new CannonInstance(hero, start, shot);
    }

    @Override
    protected void onImpact(Hero hero, Location location, @Nullable LivingEntity victim, ImpactCause cause) {
        if (cause == ImpactCause.HIT || cause == ImpactCause.WALL) {
            playImpact(location);
        }
    }

    private void playImpact(Location location) {
        impactVisual.play(location);
        impactSound.play(location);
    }

    private final class CannonInstance extends ProjectileInstance {
        CannonInstance(Hero hero, Location start, ShotParams shot) {
            super(hero, start, shot);
        }

        @Override
        protected boolean checkCollisions(Location prevLoc) {
            Vector step = currentLoc.toVector().subtract(prevLoc.toVector());
            double stepLength = step.length();
            if (stepLength < 1.0E-6) return false;

            Vector dir = step.clone().multiply(1.0 / stepLength);
            World world = prevLoc.getWorld();
            RayTraceResult wall = world.rayTraceBlocks(prevLoc, dir, stepLength, FluidCollisionMode.NEVER, true);
            double scanDist = wall != null ? wall.getHitPosition().distance(prevLoc.toVector()) : stepLength;

            PowderKegs pk = kegs(hero);
            for (double d = 0; d <= scanDist; d += KEG_SCAN_STEP) {
                Vector p = prevLoc.toVector().add(dir.clone().multiply(d));
                Keg keg = pk.kegNear(world, p, kegHitRadius);
                if (keg != null) {
                    Location hitLoc = p.toLocation(world);
                    if (!PracticeManager.isWithinPracticeBounds(hero, hitLoc)) break;
                    impactLocation = hitLoc;
                    pk.shootKeg(hero, keg, kegDamage, -1); // mid-air: full blast
                    playImpact(hitLoc);
                    return true;
                }
            }
            return super.checkCollisions(prevLoc);
        }
    }
}
