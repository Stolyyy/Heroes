package me.stolyy.heroes.ability.kit.redpool;

import me.stolyy.heroes.ability.template.Dash;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.mechanics.StatusEffects;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Pose;
import org.bukkit.util.Vector;

/**
 * Quick Draw (PRIMARY, {@code type: quickdraw}). Redpool crouches for {@code windup}, then crosses
 * {@code speed * duration} blocks in a few ticks, cutting everyone on the line. The aim locks as the crouch
 * starts, so enemies can step off the line. Hitting someone never shortens the dash; only blocks stop it.
 */
public class QuickDraw extends Dash {
    private Vector aim;
    private boolean crouching;

    public QuickDraw(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
    }

    static boolean isDashing(Hero hero) {
        return hero.findAbility(QuickDraw.class).map(dash -> dash.currentDash != null).orElse(false);
    }

    /** As a head he needs an arm back to draw. */
    @Override
    protected boolean canUse(Hero hero) {
        return super.canUse(hero) && NotDeadYet.arms(hero) >= 1;
    }

    @Override
    protected void onCast(Hero hero) {
        aim = hero.getController().getLocation().getDirection().normalize();
    }

    @Override
    protected void onWindupStart(Hero hero) {
        super.onWindupStart(hero);
        if (NotDeadYet.isHeadless(hero)) return;
        crouching = true;
        hero.getController().getEntity().setPose(Pose.SNEAKING, true);
    }

    @Override
    public void perform(Hero hero) {
        standUp(hero);
        // Stunned or pinned during the crouch: the draw is lost and the cooldown runs.
        if (hero.status().blocks(StatusEffects.Restriction.MOVE)
                || hero.status().blocks(StatusEffects.Restriction.ABILITIES)) return;
        hero.getController().getEntity().swingMainHand();
        super.perform(hero);
    }

    @Override
    protected Vector dashDirection(Hero hero) {
        return aim;
    }

    private void standUp(Hero hero) {
        if (!crouching) return;
        crouching = false;
        LivingEntity self = hero.getController() != null ? hero.getController().getEntity() : null;
        if (self != null) self.setPose(Pose.STANDING, false);
    }

    @Override
    public void onDeath(Hero hero) {
        super.onDeath(hero);
        standUp(hero);
    }

    @Override
    public void onOwnerLost(Hero hero) {
        super.onOwnerLost(hero);
        standUp(hero);
    }
}
