package me.stolyy.heroes.ability.kit.gravyjones;

import me.stolyy.heroes.ability.Ability;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.vfx.effect.ModelRef;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;

/**
 * Shared contract implemented by {@link PowderKegs} and alternate powder-keg variants so
 * {@link Cannon}, {@link Flintlock}, whirlpools, and krakens can interact with whichever keg
 * ability is equipped on the hero without duplicating weapon classes.
 */
public interface KegHost extends Ability {
    record RayHit(Object keg, double distance) {}

    @Nullable Object kegNear(World world, Vector point, double radius);

    @Nullable RayHit firstKegOnRay(World world, Vector origin, Vector dir, double maxDistance);

    void shootKeg(Hero hero, Object keg, int amount, double airDamage);

    void pullKegs(Location center, double radius, double step);

    void damageKegsNear(Hero hero, Location center, double radius, int amount);

    void lob(Hero hero, Location from, Vector velocity, int hp, boolean explodeOnContact);

    ModelRef kegModel();

    double throwGravity();
}
