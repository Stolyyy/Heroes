package me.stolyy.heroes.ability.kit.flush;

import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.util.GameConfigManager;
import org.bukkit.configuration.ConfigurationSection;

/**
 * Lightning Phase (passive on a key, DROP by default): Lightning Blitz's phase alt cast — the bolt
 * as normal, then a dash that goes the full distance straight through thin walls. Needs Lightning
 * Blitz ready and starts its cooldown, on top of this key's own {@code cooldown}.
 */
public class LightningPhase extends BaseAbility {
    private LightningBlitz blitz;

    public LightningPhase(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
    }

    private LightningBlitz blitz(Hero hero) {
        if (blitz == null) blitz = hero.requireAbility(LightningBlitz.class);
        return blitz;
    }

    @Override
    protected boolean canUse(Hero hero) {
        if (blitz(hero).readyForPhase(hero)) return true;
        hero.getController().sendActionBar(GameConfigManager.getMessage("ability.flush.blitz-not-ready"));
        return false;
    }

    @Override
    public void perform(Hero hero) {
        blitz(hero).castPhase(hero);
    }
}
