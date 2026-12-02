package me.stolyy.heroes.ability.kit.blud;

import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import org.bukkit.configuration.ConfigurationSection;

/**
 * Hidden {@code PASSIVE_DROP} companion for {@link BludDoping} (unnamed in YML so
 * {@code CosmeticManager.resolvePassiveSlots} skips it while {@code BludDoping} owns the single
 * dual-input passive card).
 */
public class BludDopingDrop extends BaseAbility {
    private BludDoping doping;

    public BludDopingDrop(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
    }

    @Override
    public void initialize(Hero hero) {
        this.doping = hero.findAbility(BludDoping.class)
                .orElseThrow(() -> new IllegalStateException(
                        "BludDopingDrop on hero '" + hero.getName() + "' requires a BludDoping passive"));
    }

    @Override
    protected boolean canUse(Hero hero) {
        return doping.canDropStack(hero);
    }

    @Override
    public void perform(Hero hero) {
        doping.dropStack(hero);
    }
}
