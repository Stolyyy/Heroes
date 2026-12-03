package me.stolyy.heroes.ability.kit.deadpool;

import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import org.bukkit.configuration.ConfigurationSection;

/**
 * The "In the Bag" hotbar card - listed first among the passives, so it sits in the last hotbar slot.
 * {@link BagOfTricks} paints it as whatever comes out of the bag next. No effect of its own.
 */
public class BagCard extends BaseAbility {
    public BagCard(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
    }

    @Override
    public void perform(Hero hero) {}
}
