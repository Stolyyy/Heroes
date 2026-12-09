package me.stolyy.heroes.ability.kit.greenhood;

import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import org.bukkit.configuration.ConfigurationSection;

/**
 * Green Hood's sneak passive ({@code type: tripminedetonate}, {@code activation: SNEAK}):
 * detonates the planted {@link TripmineArrow} mine he is currently looking at.
 */
public class TripmineDetonate extends BaseAbility {
    private final double maxAngleDeg;
    private final double maxRange;

    public TripmineDetonate(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.maxAngleDeg = Configs.requireDouble(this.config, "detonate_angle_deg");
        this.maxRange = Configs.requireDouble(this.config, "detonate_range");
    }

    @Override
    public void perform(Hero hero) {
        hero.findAbility(TripmineArrow.class)
                .ifPresent(tripmine -> tripmine.detonateLookedAt(hero, maxAngleDeg, maxRange));
    }
}
