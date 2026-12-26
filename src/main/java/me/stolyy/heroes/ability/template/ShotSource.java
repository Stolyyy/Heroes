package me.stolyy.heroes.ability.template;

/**
 * An ability whose shots land somewhere another ability can answer (Charkole's mini meteors). Every
 * {@link Projectile} is one.
 */
public interface ShotSource {
    ShotLandings landings();
}
