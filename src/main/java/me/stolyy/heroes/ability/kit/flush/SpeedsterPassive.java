package me.stolyy.heroes.ability.kit.flush;

import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import org.bukkit.configuration.ConfigurationSection;

/**
 * Flush's Passive ({@code type: speedster}): permanently increases Flush's movement speed and
 * shortens his jab cooldown so he feels like a crisp high-tempo speedster.
 */
public class SpeedsterPassive extends BaseAbility {
    private final double speedMultiplier;
    private final double jabCooldownMultiplier;

    public SpeedsterPassive(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.speedMultiplier = Configs.requireDouble(this.config, "speed_multiplier");
        this.jabCooldownMultiplier = Configs.requireDouble(this.config, "jab_cooldown_multiplier");
    }

    @Override
    public void initialize(Hero hero) {
        super.initialize(hero);
        if (hero.getController() != null) {
            hero.getAttributes().addSpeedMultiplier(hero.getController(), this, speedMultiplier);
        }
        hero.getCombat().addCooldownMultiplier(this, jabCooldownMultiplier);
    }

    @Override
    public void perform(Hero hero) {}

    @Override
    public void onOwnerLost(Hero hero) {
        if (hero.getController() != null) {
            hero.getAttributes().removeSpeedModifier(hero.getController(), this);
        }
        hero.getCombat().removeCooldownModifier(this);
        super.onOwnerLost(hero);
    }
}
