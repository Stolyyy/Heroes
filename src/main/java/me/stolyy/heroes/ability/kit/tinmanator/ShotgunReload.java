package me.stolyy.heroes.ability.kit.tinmanator;

import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import org.bukkit.configuration.ConfigurationSection;

/** Reload (passive on a key, DROP/Q by default): start loading shells into the shotgun's tube now. */
public class ShotgunReload extends BaseAbility {
    public ShotgunReload(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
    }

    @Override
    public void perform(Hero hero) {
        hero.requireAbility(TermShotgun.class).manualReload(hero);
    }
}
