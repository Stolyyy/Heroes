package me.stolyy.heroes.ability.kit.flush;

import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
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
        if (hero.getController() != null) {
            hero.getController().sendActionBar(Component.text("Lightning Blitz isn't ready", NamedTextColor.RED));
        }
        return false;
    }

    @Override
    public void perform(Hero hero) {
        blitz(hero).castPhase(hero);
    }
}
