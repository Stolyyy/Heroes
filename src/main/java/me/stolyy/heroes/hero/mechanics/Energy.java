package me.stolyy.heroes.hero.mechanics;

import me.stolyy.heroes.hero.HeroStats;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.util.ModifierStack;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Set;

public class Energy {
    private int baseMaxEnergy;
    private float baseRegenPerTick;
    private boolean baseCanRegen;
    private float currentEnergy;
    private boolean displaySuppressed = false;

    private final ModifierStack maxEnergyMods = new ModifierStack();
    private final ModifierStack regenMods = new ModifierStack();
    private final LinkedHashMap<Object, Float> regenOverrides = new LinkedHashMap<>();
    private final Set<Object> regenBlockers = new LinkedHashSet<>();

    public Energy(HeroStats.EnergyStats stats) {
        apply(stats);
        this.currentEnergy = Math.min(getMaxEnergy(), stats.startingEnergy());
    }

    /** Updates base energy parameters without discarding active keyed modifiers, overrides, or blockers. */
    public void apply(HeroStats.EnergyStats stats) {
        this.baseMaxEnergy = stats.maxEnergy();
        this.baseRegenPerTick = (float) stats.energyPerTick();
        this.baseCanRegen = stats.canIncreaseEnergy();
        clampCurrentEnergy();
    }

    public void tick(Controller controller) {
        if (canRegen()) {
            changeEnergy(getRegenPerTick());
        }
        updateDisplay(controller);
    }

    public boolean tryConsume(Controller controller, float cost) {
        if (currentEnergy >= cost) {
            changeEnergy(-cost);
            updateDisplay(controller);
            return true;
        }
        return false;
    }

    public void changeEnergy(float amount) {
        currentEnergy = Math.min(getMaxEnergy(), Math.max(0, currentEnergy + amount));
    }

    public void setEnergy(float amount) {
        currentEnergy = Math.min(getMaxEnergy(), Math.max(0, amount));
    }

    private void clampCurrentEnergy() {
        currentEnergy = Math.min(getMaxEnergy(), Math.max(0, currentEnergy));
    }

    public boolean canRegen() {
        return baseCanRegen && regenBlockers.isEmpty();
    }

    public void blockRegen(Object key) {
        regenBlockers.add(key);
    }

    public void unblockRegen(Object key) {
        regenBlockers.remove(key);
    }

    public void addMaxEnergyMultiplier(Object key, double mult) {
        maxEnergyMods.putMult(key, mult);
        clampCurrentEnergy();
    }

    public void addMaxEnergyFlat(Object key, double delta) {
        maxEnergyMods.putFlat(key, delta);
        clampCurrentEnergy();
    }

    public void removeMaxEnergyModifier(Object key) {
        maxEnergyMods.remove(key);
        clampCurrentEnergy();
    }

    public void addRegenMultiplier(Object key, double mult) {
        regenMods.putMult(key, mult);
    }

    public void addRegenFlat(Object key, double delta) {
        regenMods.putFlat(key, delta);
    }

    public void removeRegenModifier(Object key) {
        regenMods.remove(key);
    }

    /** Sets a temporary absolute regen override; re-inserts so the most recently applied override wins. */
    public void setRegenOverride(Object key, float regenPerTick) {
        regenOverrides.remove(key);
        regenOverrides.put(key, regenPerTick);
    }

    public void removeRegenOverride(Object key) {
        regenOverrides.remove(key);
    }

    public void clearModifiers() {
        maxEnergyMods.clear();
        regenMods.clear();
        regenOverrides.clear();
        regenBlockers.clear();
        clampCurrentEnergy();
    }

    public float getCurrentEnergy() {
        return currentEnergy;
    }

    /** Unmodified base maximum energy from hero config (used as the denominator for the XP bar HUD). */
    public int getBaseMaxEnergy() {
        return baseMaxEnergy;
    }

    /** Effective maximum energy after active cap modifiers (clamped to >= 0). */
    public int getMaxEnergy() {
        return (int) Math.max(0L, Math.round(maxEnergyMods.evaluate(baseMaxEnergy, 0.0)));
    }

    public float getRegenPerTick() {
        if (!regenOverrides.isEmpty()) {
            float latest = baseRegenPerTick;
            for (float v : regenOverrides.values()) {
                latest = v;
            }
            return latest;
        }
        return (float) regenMods.evaluate(baseRegenPerTick);
    }

    /** Suppresses XP-bar writes when a hero passive (e.g. Crossbone's Quiver) owns the XP HUD. */
    public void suppressDisplay(boolean suppressed) {
        this.displaySuppressed = suppressed;
    }

    private void updateDisplay(Controller controller) {
        if (displaySuppressed) return;
        if (baseMaxEnergy > 0) {
            float progress = Math.max(0f, Math.min(1f, currentEnergy / (float) baseMaxEnergy));
            controller.updateEnergyDisplay(progress, (int) currentEnergy);
        } else {
            controller.updateEnergyDisplay(0, 0);
        }
    }
}
