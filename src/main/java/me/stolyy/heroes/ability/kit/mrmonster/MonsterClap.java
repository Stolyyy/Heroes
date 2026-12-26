package me.stolyy.heroes.ability.kit.mrmonster;

import me.stolyy.heroes.ability.template.Projectile;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import org.bukkit.configuration.ConfigurationSection;

/** Boom clap ({@code type: monsterclap}): a plain {@link Projectile} that, like his other midair forms, waits for a Rampage to end. */
public class MonsterClap extends Projectile {
    private final boolean blockDuringPrimary;

    public MonsterClap(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.blockDuringPrimary = Configs.requireBoolean(this.config, "block_during_primary");
    }

    @Override
    protected boolean canUse(Hero hero) {
        return !(blockDuringPrimary && MonsterKit.isLeaping(hero)) && super.canUse(hero);
    }
}
