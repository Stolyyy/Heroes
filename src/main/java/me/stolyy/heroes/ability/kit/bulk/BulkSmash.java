package me.stolyy.heroes.ability.kit.bulk;

import me.stolyy.heroes.ability.template.LeapSlam;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import org.bukkit.configuration.ConfigurationSection;

/** Bulk's ult: {@link LeapSlam} repeated {@code smash_count} times, with his secondary cooling faster while it lasts. */
public class BulkSmash extends LeapSlam {
    private final int smashCount;
    private final double secondaryCooldownMultiplier;

    private int smashesRemaining = 0;

    public BulkSmash(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);

        this.smashCount = Configs.requireInt(this.config, "smash_count");
        if (smashCount < 1) {
            throw new IllegalStateException("BulkSmash requires smash_count >= 1, got " + smashCount);
        }
        this.secondaryCooldownMultiplier = Configs.requireDouble(this.config, "secondary_cooldown_multiplier");
    }

    @Override
    protected void onLeapStart(Hero hero) {
        smashesRemaining = smashCount;

        if (hero.getSecondaryAbility() != null) {
            hero.getSecondaryAbility().addCooldownMultiplier(this, secondaryCooldownMultiplier);
        }
    }

    @Override
    protected void onCycleStart(Hero hero) {
        smashesRemaining--;
    }

    @Override
    protected boolean repeatsAfterLanding(Hero hero) {
        return smashesRemaining > 0;
    }

    @Override
    protected void onLeapEnd(Hero hero) {
        smashesRemaining = 0;

        if (hero.getSecondaryAbility() != null) {
            hero.getSecondaryAbility().removeCooldownModifier(this);
        }
    }

    @Override
    public String getActiveStatusText() {
        if (!isActive()) return null;
        return (smashesRemaining + 1) + (smashesRemaining == 0 ? " smash left" : " smashes left");
    }
}
