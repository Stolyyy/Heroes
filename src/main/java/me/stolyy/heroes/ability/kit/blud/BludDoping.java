package me.stolyy.heroes.ability.kit.blud;

import me.stolyy.heroes.ability.Cooldown;
import me.stolyy.heroes.ability.StatTarget;
import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.util.GameConfigManager;
import me.stolyy.heroes.vfx.cosmetic.CosmeticManager;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import me.stolyy.heroes.vfx.effect.VisualEffect;
import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Blud's stack-trading passive ({@code type: bluddoping}): Shift gains a stack, Q (via
 * {@link BludDopingDrop}) drops a stack, sharing a single {@code stack_cooldown}. Each stack
 * applies scaled {@link StatTarget} modifiers (jab damage, jab knockback, speed, weight, and
 * flat max-energy cap reduction) and intensifies a crimson particle aura around Blud.
 */
public class BludDoping extends BaseAbility {
    private final int maxStacks;
    private final List<StatTarget.Modifier> perStackModifiers;
    private final SoundEffect gainSound;
    private final SoundEffect dropSound;
    private final VisualEffect auraVisual;
    private final int auraIntervalTicks;
    private final int auraCountPerStack;
    private final double auraRadius;

    // The action bar fades after about two seconds, so the stack readout is re-sent on this interval.
    private static final int INDICATOR_INTERVAL_TICKS = 20;
    // A gain, drop, max or empty message stays up this long before the readout takes the bar back.
    private static final int TRANSIENT_HOLD_TICKS = 30;

    private int stacks = 0;
    private int auraTickCounter = 0;
    private int indicatorTickCounter = 0;

    public BludDoping(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.maxStacks = Configs.requireInt(this.config, "max_stacks");
        long stackCooldownMs = Math.round(Configs.requireDouble(this.config, "stack_cooldown") * 1000.0);
        this.cooldown = new Cooldown(stackCooldownMs, getEnergyCost(), 0);
        this.perStackModifiers = StatTarget.parseList(this.config, "per_stack_modifiers", "BludDoping '" + name + "'");
        this.gainSound = SoundEffect.optional(this.config, "visuals.gain_sound");
        this.dropSound = SoundEffect.optional(this.config, "visuals.drop_sound");
        this.auraVisual = VisualEffect.optional(this.config, "visuals.aura_visual");
        this.auraIntervalTicks = Configs.requireInt(this.config, "visuals.aura_interval_ticks");
        this.auraCountPerStack = Configs.requireInt(this.config, "visuals.aura_count_per_stack");
        this.auraRadius = Configs.requireDouble(this.config, "visuals.aura_radius");
    }

    public int getStacks() {
        return stacks;
    }

    public int getMaxStacks() {
        return maxStacks;
    }

    @Override
    protected boolean canUse(Hero hero) {
        if (stacks >= maxStacks) {
            showTransient(hero, GameConfigManager.getMessage("ability.blud-doping.max",
                    Map.of("stacks", String.valueOf(stacks), "max", String.valueOf(maxStacks))));
            return false;
        }
        return true;
    }

    @Override
    public void perform(Hero hero) {
        setStacks(hero, stacks + 1);
        gainSound.play(hero.getController().getLocation(), hero.getController());
        showTransient(hero, GameConfigManager.getMessage("ability.blud-doping.gain",
                Map.of("stacks", String.valueOf(stacks), "max", String.valueOf(maxStacks))));
    }

    boolean canDropStack(Hero hero) {
        if (!cooldown.isReady((int) hero.getEnergy().getCurrentEnergy())) {
            return false;
        }
        if (stacks <= 0) {
            showTransient(hero, GameConfigManager.getMessage("ability.blud-doping.empty"));
            return false;
        }
        return true;
    }

    void dropStack(Hero hero) {
        cooldown.start();
        setStacks(hero, stacks - 1);
        dropSound.play(hero.getController().getLocation(), hero.getController());
        showTransient(hero, GameConfigManager.getMessage("ability.blud-doping.drop",
                Map.of("stacks", String.valueOf(stacks), "max", String.valueOf(maxStacks))));
    }

    /** Shows a one-off message and keeps the standing readout off the action bar while it is read. */
    private void showTransient(Hero hero, Component message) {
        hero.getController().sendActionBar(message);
        indicatorTickCounter = INDICATOR_INTERVAL_TICKS - TRANSIENT_HOLD_TICKS;
    }

    private void setStacks(Hero hero, int targetStacks) {
        int clamped = Math.max(0, Math.min(maxStacks, targetStacks));
        if (clamped == stacks) return;
        stacks = clamped;
        applyModifiers(hero);
        CosmeticManager.refreshPassiveCard(hero, this);
    }

    private void applyModifiers(Hero hero) {
        if (stacks <= 0) {
            clearModifiers(hero);
            return;
        }
        for (StatTarget.Modifier mod : perStackModifiers) {
            double scaled = mod.op() == StatTarget.Op.MULT
                    ? 1.0 + (mod.value() - 1.0) * stacks
                    : mod.value() * stacks;
            mod.target().apply(hero, this, mod.op(), scaled);
        }
    }

    private void clearModifiers(Hero hero) {
        for (StatTarget.Modifier mod : perStackModifiers) {
            mod.remove(hero, this);
        }
    }

    @Override
    protected void onTick(Hero hero) {
        if (hero.isRespawning() || hero.isEliminated()) return;
        if (++indicatorTickCounter >= INDICATOR_INTERVAL_TICKS) {
            indicatorTickCounter = 0;
            hero.getController().sendActionBar(GameConfigManager.getMessage("ability.blud-doping.indicator",
                    Map.of("stacks", String.valueOf(stacks), "max", String.valueOf(maxStacks))));
        }
        if (stacks <= 0 || auraIntervalTicks <= 0 || auraCountPerStack <= 0) return;
        if (++auraTickCounter < auraIntervalTicks) return;
        auraTickCounter = 0;

        Location center = hero.getController().getCenter();
        int count = stacks * auraCountPerStack;
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        for (int i = 0; i < count; i++) {
            double angle = rng.nextDouble() * Math.PI * 2.0;
            double r = auraRadius * (0.4 + 0.6 * rng.nextDouble());
            double yOff = (rng.nextDouble() - 0.5) * 1.4;
            Location point = center.clone().add(Math.cos(angle) * r, yOff, Math.sin(angle) * r);
            auraVisual.play(point, hero.getSkin().getId());
        }
    }

    @Override
    public List<Component> passiveCardExtras(Controller controller) {
        return List.of(
                GameConfigManager.getMessage("ability.blud-doping.card-controls"),
                GameConfigManager.getMessage("ability.blud-doping.card-stacks",
                        Map.of("stacks", String.valueOf(stacks), "max", String.valueOf(maxStacks)))
        );
    }

    @Override
    public void onStatsReset(Hero hero) {
        auraTickCounter = 0;
        if (stacks != 0) {
            stacks = 0;
            clearModifiers(hero);
            CosmeticManager.refreshPassiveCard(hero, this);
        }
    }

    /** Stacks and their stat changes are kept across death and respawn; only a new match or losing the hero clears them. */
    @Override
    public void onDeath(Hero hero) {
        super.onDeath(hero);
        auraTickCounter = 0;
    }

    @Override
    public void onOwnerLost(Hero hero) {
        super.onOwnerLost(hero);
        auraTickCounter = 0;
        if (stacks != 0) {
            stacks = 0;
            clearModifiers(hero);
        }
    }
}
