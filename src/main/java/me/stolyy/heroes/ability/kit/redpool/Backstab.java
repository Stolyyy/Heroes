package me.stolyy.heroes.ability.kit.redpool;

import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import org.bukkit.configuration.ConfigurationSection;

/**
 * The stab behind him of {@link Skewer} on a key of its own ({@code type: backstab}, {@code activation: SNEAK}).
 * Its numbers are the Skewer's {@code behind:} section and both share the Skewer's cooldown, so it has to come after
 * it in the file. Sneaking next to a wall in the air grabs the wall instead.
 */
public class Backstab extends BaseAbility {
    public Backstab(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
    }

    @Override
    public void initialize(Hero hero) {
        super.initialize(hero);
        this.cooldown = hero.requireAbility(Skewer.class).getCooldownObject();
    }

    @Override
    protected boolean canUse(Hero hero) {
        return !NotDeadYet.isHeadless(hero) && !DeadpoolParkour.isAtWall(hero);
    }

    @Override
    public void perform(Hero hero) {
        hero.requireAbility(Skewer.class).stab(hero, true);
    }
}
