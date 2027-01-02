package me.stolyy.heroes.ability.kit.flush;

import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.ability.Ability;
import me.stolyy.heroes.ability.template.ActiveAbility;
import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import org.bukkit.configuration.ConfigurationSection;

import java.util.List;

/**
 * Speed Force (passive, {@code type: speedforce}): his primary and secondary charge up his energy bar, which drains
 * all the time. The fuller it is, the longer both take to recharge: from their normal cooldown with an empty bar up to
 * {@code max_cooldown_mult} times that with a full one. Cooldowns already running follow the bar too. Nothing he does
 * during his ultimate charges it.
 */
public class SpeedForce extends BaseAbility {
    private final double primaryGain;
    private final double secondaryGain;
    private final double drainPerTick;
    private final double maxCooldownMult;

    private double appliedMult = 1.0;

    public SpeedForce(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.primaryGain = Configs.requireDouble(this.config, "primary_gain");
        this.secondaryGain = Configs.requireDouble(this.config, "secondary_gain");
        this.drainPerTick = Configs.requireDouble(this.config, "drain_per_second") / Heroes.TICKS_PER_SECOND;
        this.maxCooldownMult = Configs.requireDouble(this.config, "max_cooldown_mult");
        if (maxCooldownMult < 1) {
            throw new IllegalStateException("Speed Force max_cooldown_mult must be >= 1, got " + maxCooldownMult);
        }
    }

    @Override
    public void perform(Hero hero) {}

    @Override
    public void onAbilityUse(Hero hero, Ability ability) {
        if (isUltActive(hero)) return;
        double gain = switch (ability.getType()) {
            case PRIMARY -> primaryGain;
            case SECONDARY -> secondaryGain;
            default -> 0;
        };
        if (gain <= 0) return;
        hero.getEnergy().changeEnergy((float) gain);
        stretchCooldowns(hero);
    }

    private static boolean isUltActive(Hero hero) {
        return hero.getSmashAbility() instanceof ActiveAbility ultimate && ultimate.isActive();
    }

    @Override
    protected void onTick(Hero hero) {
        if (hero.isRespawning()) return;
        hero.getEnergy().changeEnergy((float) -drainPerTick);
        stretchCooldowns(hero);
    }

    private void stretchCooldowns(Hero hero) {
        double charge = hero.getEnergy().getCurrentEnergy() / hero.getEnergy().getMaxEnergy();
        double mult = 1.0 + (maxCooldownMult - 1.0) * charge;
        if (mult == appliedMult) return;
        appliedMult = mult;
        for (Ability ability : List.of(hero.getPrimaryAbility(), hero.getSecondaryAbility())) {
            ability.addCooldownMultiplier(this, mult);
        }
    }

    @Override
    public void onDeath(Hero hero) {
        super.onDeath(hero);
        hero.getEnergy().setEnergy(0);
        stretchCooldowns(hero);
    }
}
