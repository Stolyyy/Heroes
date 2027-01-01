package me.stolyy.heroes.ability.kit.sato;

import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import org.bukkit.configuration.ConfigurationSection;
import org.jetbrains.annotations.Nullable;

/**
 * An orb with a key of its own (Bloo and Radd). One can be out at a time, and its cooldown starts
 * when it ends. Pressing the key while there is an orb to control is a recast instead of a cast: one
 * gear up for the orb he steers, or taking control of one he does not.
 */
abstract class SatoColourOrb extends SatoOrbAbility {

    protected SatoColourOrb(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        if (!deferCooldown) {
            throw new IllegalStateException(getName() + " needs cooldown_starts: RESOLVE (its cooldown starts when the orb ends)");
        }
    }

    /** True when this press started on a fresh click; a held key must never shift gears. */
    protected abstract boolean isFreshPress(Hero hero);

    /** Called when a press fired or recast something. */
    protected void onPressUsed(Hero hero) {}

    /** A click that didn't fire anything: recasts the orb this key controls, if there is one. */
    protected final void recastByClick(Hero hero) {
        OrbInstance orb = recastTarget(hero);
        if (orb != null) combinatorics(hero).recast(orb);
    }

    /** Out in the world, or locked by the Blurple it merged into. */
    private boolean isColourOut(Hero hero) {
        return activeOrb() != null || combinatorics(hero).activeBlurple() != null;
    }

    @Override
    public boolean isDeployed(Hero hero) {
        return isColourOut(hero);
    }

    @Override
    protected boolean canUse(Hero hero) {
        return !isColourOut(hero);
    }

    @Override
    protected boolean canRecast(Hero hero) {
        return isFreshPress(hero) && recastTarget(hero) != null;
    }

    @Override
    protected boolean tryRecast(Hero hero) {
        combinatorics(hero).recast(recastTarget(hero));
        onPressUsed(hero);
        return true;
    }

    @Override
    public void perform(Hero hero) {
        super.perform(hero);
        onPressUsed(hero);
    }

    /** The orb this key controls right now, or {@code null} when a press should cast instead. */
    private @Nullable OrbInstance recastTarget(Hero hero) {
        OrbInstance own = activeOrb();
        return own != null ? own : combinatorics(hero).activeBlurple();
    }

    @Override
    protected void onOrbExpired(Hero hero, OrbInstance orb) {
        resolveCooldown(hero);
    }

    /** Starts {@code mult} of the cooldown after a merge, if this orb's cast is still waiting for it. */
    void resolveAfterMerge(Hero hero, double mult) {
        if (!isAwaitingCooldownResolve()) return;
        resolveCooldown(hero);
        shortenCooldownTo(mult);
    }

    private void shortenCooldownTo(double mult) {
        cooldown.reduceCooldown(Math.round(cooldown.getCooldownDuration() * (1.0 - mult)));
    }
}
