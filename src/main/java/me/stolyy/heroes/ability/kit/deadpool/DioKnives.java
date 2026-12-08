package me.stolyy.heroes.ability.kit.deadpool;

import me.stolyy.heroes.ability.template.Projectile;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.util.Vector;

/**
 * Knives (primary): throws {@code knives} knives at once in a flat fan {@code fan_deg} apart. They're
 * ordinary projectiles, so during The World's time stop they fly a few blocks and hang in the air until
 * time resumes.
 */
public class DioKnives extends Projectile {
    private final int knives;
    private final double fanDeg;

    public DioKnives(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.knives = Configs.requireInt(this.config, "knives");
        this.fanDeg = Configs.requireDouble(this.config, "fan_deg");
    }

    @Override
    protected void fireSingleShot(Hero hero) {
        ShotParams shot = shotParamsFor(hero);
        Location start = getStartLocation(hero);
        shot.fireSound().play(hero.getController().getLocation(), hero.getController());
        Vector aim = start.getDirection().normalize();
        for (int i = 0; i < knives; i++) {
            double offset = (i - (knives - 1) / 2.0) * fanDeg;
            Vector dir = aim.clone().rotateAroundAxis(new Vector(0, 1, 0), Math.toRadians(offset)).normalize();
            activeProjectiles.add(new ProjectileInstance(hero, start, dir, shot));
        }
    }
}
