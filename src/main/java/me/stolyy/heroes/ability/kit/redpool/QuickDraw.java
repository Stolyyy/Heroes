package me.stolyy.heroes.ability.kit.redpool;

import me.stolyy.heroes.ability.template.CrouchDash;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import org.bukkit.configuration.ConfigurationSection;

/** Quick Draw (PRIMARY, {@code type: quickdraw}): Redpool's {@link CrouchDash} with a katana. */
public class QuickDraw extends CrouchDash {
    public QuickDraw(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
    }

    static boolean isDashing(Hero hero) {
        return hero.findAbility(QuickDraw.class).map(dash -> dash.currentDash != null).orElse(false);
    }

    /** Crouching for the dash or dashing. */
    static boolean isBusy(Hero hero) {
        return hero.findAbility(QuickDraw.class).map(dash -> dash.isWindingUp() || dash.currentDash != null).orElse(false);
    }

    /** As a head he needs an arm back to draw. */
    @Override
    protected boolean canUse(Hero hero) {
        return super.canUse(hero) && NotDeadYet.arms(hero) >= 1 && !FinalDraw.isDrawing(hero);
    }

    @Override
    protected boolean showsCrouch(Hero hero) {
        return !NotDeadYet.isHeadless(hero);
    }

    /** One dash back: a charge if this kit has charges, otherwise the whole cooldown. */
    void readyAgain() {
        if (ammo != null) ammo.addAmmo(1);
        cooldown.forceReady();
    }
}
