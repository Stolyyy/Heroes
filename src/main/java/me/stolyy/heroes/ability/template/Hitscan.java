package me.stolyy.heroes.ability.template;

import me.stolyy.heroes.ability.AbilityType;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.VisualEffect;
import me.stolyy.heroes.physics.Hitbox;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.Vector;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Instantaneous ranged ray-sweep template with optional burst firing and dropoff scaling.
 */
public class Hitscan extends RangedAbility {

    public Hitscan(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
    }

    public Hitscan(ConfigurationSection config, HeroSkin skin, AbilityType explicitType) {
        super(config, skin, explicitType);
    }

    @Override
    protected void fireSingleShot(Hero hero) {
        Controller controller = hero.getController();
        LivingEntity shooter = controller.getEntity();
        Location start = getStartLocation(hero);
        Vector direction = getDirection(start);
        ShotParams shot = shotParamsFor(hero);

        shot.fireSound().play(controller.getLocation(), controller);

        // A practicing caster's ray stops at the arena wall instead of reaching across the lobby.
        Vector normalizedDir = direction.clone().normalize();
        double reach = PracticeManager.clampPracticeRange(hero, start, normalizedDir, range);
        if (reach <= 0) return;

        Map<UUID, Long> worldTargetHistory = hitIntervalMs > 0 ? persistentHitHistory : new HashMap<>();
        withActiveShot(shot, worldTargetHistory, () -> {
            Hitbox hitbox = Hitbox.cylinder(start, direction, Math.max(0.1, radius), reach)
                    .exclude(shooter)
                    .filter(victim -> PracticeManager.isWithinPracticeBounds(hero, victim.getLocation()))
                    .checkWalls(!piercesWalls)
                    .pierce(piercesPlayers)
                    .attackDamage(shot.damage() != null ? shot.damage() : damage)
                    .shareWorldTargetHistory(worldTargetHistory)
                    .onHit((victim, loc) -> {
                        lastHitDistance = start.distance(loc);
                        currentDirection = direction.clone().normalize();
                        onHit(hero, victim, loc);
                    })
                    .onHitWall(loc -> onHitWall(hero, loc))
                    .onExpire(loc -> onExpire(hero, loc));

            if (hitIntervalMs > 0) {
                hitbox.shareHitHistory(persistentHitHistory, hitIntervalMs);
            }

            hitbox.excludeTeammates(shooter);

            // Set before the check, not only inside the hit lambda: RangedAbility.onHitWall now reads
            // currentDirection to give Aoe a real trajectory, and a shot that hits a WALL never runs
            // the hit lambda — so without this it would resolve against the previous shot's heading.
            currentDirection = direction.clone().normalize();
            hitbox.check();

            double finalDist = hitbox.getWallHitLocation() != null ? start.distance(hitbox.getWallHitLocation()) : reach;
            displayTrail(hero, start, direction, finalDist);
        });
    }

    protected void displayTrail(Hero hero, Location start, Vector direction, double distance) {
        VisualEffect tv = activeShot() != null ? activeShot().trailVisual() : trailVisual;
        tv.playAlong(start, direction, distance, trailSpacing, hero.getSkin().getId());
    }
}
