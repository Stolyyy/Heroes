package me.stolyy.heroes.ability.kit.sato;

import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.mechanics.StatusEffects;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import org.bukkit.configuration.ConfigurationSection;

/**
 * Sato's sneak passive ({@code type: satosustain}, {@code activation: SNEAK}): a tap adds lifespan to
 * every orb he has out, and while sneak is held their time left grows by
 * {@code hold_gain_ms_per_second} instead of running down. Sneaking slows his walking only as much as
 * {@code sneak_walk_speed} says.
 */
public class SatoSustain extends BaseAbility {
    private final double holdTicksPerTick;
    private final double sneakWalkSpeed;
    private boolean sneakSpeedApplied;

    public SatoSustain(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        double gainMsPerSecond = Configs.requireDouble(this.config, "hold_gain_ms_per_second");
        if (!(gainMsPerSecond >= 0)) {
            throw new IllegalStateException("SatoSustain hold_gain_ms_per_second must be >= 0, got " + gainMsPerSecond);
        }
        // One tick of lifespan per tick only makes up for the time that passes.
        this.holdTicksPerTick = 1.0 + gainMsPerSecond / 1000.0;
        this.sneakWalkSpeed = Configs.requireDouble(this.config, "sneak_walk_speed");
        if (!(sneakWalkSpeed >= 0 && sneakWalkSpeed <= 1)) {
            throw new IllegalStateException("SatoSustain sneak_walk_speed must be 0 to 1, got " + sneakWalkSpeed);
        }
    }

    @Override
    protected boolean canUse(Hero hero) {
        return !hero.requireAbility(Combinatorics.class).liveOrbs(hero).isEmpty();
    }

    @Override
    public void perform(Hero hero) {
        for (SatoOrbAbility.OrbInstance orb : hero.requireAbility(Combinatorics.class).liveOrbs(hero)) {
            orb.addInputLifespan();
        }
    }

    @Override
    protected void onTick(Hero hero) {
        if (!sneakSpeedApplied) {
            sneakSpeedApplied = true;
            hero.getAttributes().setSneakingSpeed(hero.getController(), sneakWalkSpeed);
        }
        if (hero.isRespawning() || hero.status().blocks(StatusEffects.Restriction.ABILITIES)
                || !hero.getController().isSneaking()) return;
        for (SatoOrbAbility.OrbInstance orb : hero.requireAbility(Combinatorics.class).liveOrbs(hero)) {
            orb.addLifespan(holdTicksPerTick);
        }
    }

    @Override
    public void onOwnerLost(Hero hero) {
        super.onOwnerLost(hero);
        hero.getAttributes().resetSneakingSpeed(hero.getController());
    }
}
