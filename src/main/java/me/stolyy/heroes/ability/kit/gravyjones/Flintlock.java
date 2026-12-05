package me.stolyy.heroes.ability.kit.gravyjones;

import me.stolyy.heroes.ability.template.Hitscan;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.VisualEffect;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Flintlock (DROP/Q passive). An instant pistol shot along your aim up to {@code range} blocks.
 * Whichever is nearer along the line — a powder keg or an enemy — takes the shot. A placed keg
 * loses {@code keg_damage} HP, a flying keg blows immediately for {@code air_keg_damage} (or 0 for
 * a close/early barrel jump), and an enemy takes light {@code damage}/{@code knockback}.
 */
public class Flintlock extends Hitscan {
    private final int kegDamage;
    private final double airKegDamage;
    private PowderKegs kegs;

    public Flintlock(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.kegDamage = Configs.requireInt(this.config, "keg_damage");
        this.airKegDamage = Configs.requireDouble(this.config, "air_keg_damage");
    }

    private PowderKegs kegs(Hero hero) {
        if (kegs == null) kegs = hero.requireAbility(PowderKegs.class);
        return kegs;
    }

    @Override
    protected void fireSingleShot(Hero hero) {
        Controller controller = hero.getController();
        LivingEntity shooter = controller.getEntity();
        Location start = getStartLocation(hero);
        Vector direction = getDirection(start);
        if (direction.lengthSquared() < 1.0E-9) return;
        Vector normalizedDir = direction.clone().normalize();

        double reach = PracticeManager.clampPracticeRange(hero, start, normalizedDir, range);
        if (reach <= 0) return;

        ShotParams shot = shotParamsFor(hero);
        World world = start.getWorld();
        RayTraceResult wall = piercesWalls ? null
                : world.rayTraceBlocks(start, normalizedDir, reach, FluidCollisionMode.NEVER, true);
        double clearReach = wall != null ? wall.getHitPosition().distance(start.toVector()) : reach;

        PowderKegs.RayKeg keg = kegs(hero).firstKegOnRay(world, start.toVector(), normalizedDir, clearReach);
        double entityReach = keg != null ? keg.distance() : clearReach;

        Map<UUID, Long> worldTargetHistory = hitIntervalMs > 0 ? persistentHitHistory : new HashMap<>();
        boolean[] hitEnemy = {false};
        withActiveShot(shot, worldTargetHistory, () -> {
            currentDirection = normalizedDir;
            Hitbox hitbox = Hitbox.cylinder(start, normalizedDir, Math.max(0.1, radius), entityReach)
                    .exclude(shooter)
                    .excludeTeammates(shooter)
                    .filter(victim -> PracticeManager.isWithinPracticeBounds(hero, victim.getLocation()))
                    .checkWalls(false)
                    .pierce(piercesPlayers)
                    .shareWorldTargetHistory(worldTargetHistory)
                    .onHit((victim, loc) -> {
                        hitEnemy[0] = true;
                        lastHitDistance = start.distance(loc);
                        onHit(hero, victim, loc);
                    });

            if (hitIntervalMs > 0) {
                hitbox.shareHitHistory(persistentHitHistory, hitIntervalMs);
            }
            hitbox.check();
        });

        double endDist;
        if (!hitEnemy[0] && keg != null) {
            endDist = keg.distance();
            kegs(hero).shootKeg(hero, keg.keg(), kegDamage, airKegDamage);
        } else if (hitEnemy[0]) {
            endDist = lastHitDistance;
        } else {
            endDist = clearReach;
        }

        // Muzzle flash, smoke trail, and impact spark.
        Location muzzle = start.clone().add(normalizedDir.clone().multiply(0.8)).subtract(0, 0.2, 0);
        if (PracticeManager.isWithinPracticeBounds(hero, muzzle)) {
            world.spawnParticle(Particle.FLAME, muzzle, 4, 0.05, 0.05, 0.05, 0.02);
            world.spawnParticle(Particle.LARGE_SMOKE, muzzle, 3, 0.05, 0.05, 0.05, 0.02);
        }
        displayTrail(hero, start, normalizedDir, endDist);
        Location endLoc = start.clone().add(normalizedDir.clone().multiply(endDist));
        if (PracticeManager.isWithinPracticeBounds(hero, endLoc)) {
            world.spawnParticle(Particle.CRIT, endLoc, 8, 0.1, 0.1, 0.1, 0.2);
        }
        shot.fireSound().play(start, controller);
    }

    @Override
    protected void displayTrail(Hero hero, Location start, Vector direction, double distance) {
        if (distance <= 1.0) return;
        VisualEffect tv = activeShot() != null ? activeShot().trailVisual() : trailVisual;
        tv.playAlong(start, direction, distance, trailSpacing, hero.getSkin().getId(), 1.0);
    }
}
