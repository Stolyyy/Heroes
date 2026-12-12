package me.stolyy.heroes.ability.kit.flush2;

import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.util.GameConfigManager;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import org.bukkit.configuration.ConfigurationSection;

/**
 * Flush 2's dashless Lightning Throw (passive on Q / {@code DROP}): fires {@link LightningBlitz2}'s
 * extended bolt without dashing, sharing Lightning Blitz's cooldown.
 */
public class LightningThrow2 extends BaseAbility {
    private LightningBlitz2 blitz;

    public LightningThrow2(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
    }

    private LightningBlitz2 blitz(Hero hero) {
        if (blitz == null) blitz = hero.requireAbility(LightningBlitz2.class);
        return blitz;
    }

    @Override
    protected boolean canUse(Hero hero) {
        if (blitz(hero).readyForBoltThrow(hero)) return true;
        hero.getController().sendActionBar(GameConfigManager.getMessage("ability.flush.blitz-not-ready"));
        return false;
    }

    @Override
    public void perform(Hero hero) {
        blitz(hero).castBoltThrow(hero);
    }
}
