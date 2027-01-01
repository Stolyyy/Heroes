package me.stolyy.heroes.ability.kit.flush;

import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.ability.Ability;
import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.util.GameConfigManager;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import me.stolyy.heroes.vfx.effect.VisualEffect;
import org.bukkit.configuration.ConfigurationSection;

import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * Speed Force (passive, {@code type: speedforce}): his energy bar is how much Speed Force he has left. His primary
 * and secondary use it up, and it comes back once he has used neither for {@code recover_delay}. Used up completely,
 * he is burnt out for {@code burnout.seconds}: both abilities recharge slower and he loses speed while the bar
 * refills. His ultimate uses none of it.
 */
public class SpeedForce extends BaseAbility {
    private static final int PROMPT_TICKS = 4;

    private final double primaryCost;
    private final double secondaryCost;
    private final double recoverPerTick;
    private final int recoverDelayTicks;
    private final int burnoutTicks;
    private final double burnoutCooldownMult;
    private final double burnoutSpeedMult;
    private final SoundEffect burnoutSound;
    private final SoundEffect recoveredSound;
    private final VisualEffect burnoutVisual;

    private int sinceUse;
    private int burnoutLeft;

    public SpeedForce(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.primaryCost = Configs.requireDouble(this.config, "primary_cost");
        this.secondaryCost = Configs.requireDouble(this.config, "secondary_cost");
        this.recoverPerTick = Configs.requireDouble(this.config, "recover_per_second") / Heroes.TICKS_PER_SECOND;
        this.recoverDelayTicks = ticks("recover_delay");
        this.burnoutTicks = ticks("burnout.seconds");
        if (burnoutTicks < 1) throw new IllegalStateException("Speed Force burnout.seconds must be at least one tick");
        this.burnoutCooldownMult = Configs.requireDouble(this.config, "burnout.cooldown_mult");
        this.burnoutSpeedMult = Configs.requireDouble(this.config, "burnout.speed_mult");
        this.burnoutSound = SoundEffect.optional(this.config, "visuals.burnout_sound");
        this.recoveredSound = SoundEffect.optional(this.config, "visuals.recovered_sound");
        this.burnoutVisual = VisualEffect.optional(this.config, "visuals.burnout_visual");
    }

    private int ticks(String key) {
        return (int) Math.round(Configs.requireDouble(this.config, key) * Heroes.TICKS_PER_SECOND);
    }

    @Override
    public void perform(Hero hero) {}

    @Override
    public void onAbilityUse(Hero hero, Ability ability) {
        if (burnoutLeft > 0 || hero.findAbility(AfterimageUlt.class).filter(AfterimageUlt::isActive).isPresent()) return;
        double cost = switch (ability.getType()) {
            case PRIMARY -> primaryCost;
            case SECONDARY -> secondaryCost;
            default -> 0;
        };
        if (cost <= 0) return;
        sinceUse = 0;
        hero.getEnergy().changeEnergy((float) -cost);
        if (hero.getEnergy().getCurrentEnergy() <= 0) burnOut(hero);
    }

    @Override
    protected void onTick(Hero hero) {
        if (hero.isRespawning()) return;
        if (burnoutLeft > 0) {
            tickBurnout(hero);
            return;
        }
        if (++sinceUse > recoverDelayTicks) hero.getEnergy().changeEnergy((float) recoverPerTick);
    }

    private void burnOut(Hero hero) {
        Controller controller = hero.getController();
        burnoutLeft = burnoutTicks;
        for (Ability ability : slowed(hero)) ability.addCooldownMultiplier(this, burnoutCooldownMult);
        hero.getAttributes().addSpeedMultiplier(controller, this, burnoutSpeedMult);
        burnoutSound.play(controller.getLocation(), controller);
    }

    private void tickBurnout(Hero hero) {
        Controller controller = hero.getController();
        burnoutLeft--;
        hero.getEnergy().setEnergy((float) (hero.getEnergy().getMaxEnergy() * (1.0 - burnoutLeft / (double) burnoutTicks)));
        if (burnoutLeft == 0) {
            recover(hero);
            recoveredSound.play(controller.getLocation(), controller);
            return;
        }
        burnoutVisual.play(controller.getCenter());
        if (burnoutLeft % PROMPT_TICKS == 0) {
            controller.showActionBarPrompt(GameConfigManager.getMessage("ability.flush.burnt-out",
                    Map.of("seconds", String.format("%.1f", burnoutLeft / (double) Heroes.TICKS_PER_SECOND))));
        }
    }

    private void recover(Hero hero) {
        burnoutLeft = 0;
        sinceUse = 0;
        for (Ability ability : slowed(hero)) ability.removeCooldownModifier(this);
        if (hero.getController() != null) hero.getAttributes().removeSpeedModifier(hero.getController(), this);
    }

    private static List<Ability> slowed(Hero hero) {
        return Stream.of(hero.getPrimaryAbility(), hero.getSecondaryAbility()).toList();
    }

    @Override
    public void onDeath(Hero hero) {
        super.onDeath(hero);
        recover(hero);
        hero.getEnergy().setEnergy(hero.getEnergy().getMaxEnergy());
    }

    @Override
    public void onOwnerLost(Hero hero) {
        super.onOwnerLost(hero);
        recover(hero);
    }
}
