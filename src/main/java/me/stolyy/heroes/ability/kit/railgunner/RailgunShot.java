package me.stolyy.heroes.ability.kit.railgunner;

import me.stolyy.heroes.ability.template.Projectile;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;

/**
 * Railgunner's primary ({@code type: railgun}): standard fast piercing {@link Projectile} that
 * also checks his own live {@link Satchel} charges each tick to trigger {@link VolatileSatchel}.
 */
public class RailgunShot extends Projectile {

    public RailgunShot(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
    }

    @Override
    protected ProjectileInstance createInstance(Hero hero, Location start, ShotParams shot) {
        return new ProjectileInstance(hero, start, shot) {
            @Override
            public boolean tick() {
                Location prev = currentLoc.clone();
                boolean ended = super.tick();
                Location next = currentLoc.clone();
                hero.findAbility(VolatileSatchel.class)
                        .ifPresent(passive -> passive.tryDetonateOnRay(hero, prev, next));
                return ended;
            }
        };
    }
}
