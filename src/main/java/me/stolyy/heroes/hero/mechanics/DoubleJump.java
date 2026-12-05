package me.stolyy.heroes.hero.mechanics;

import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.HeroStats;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import me.stolyy.heroes.vfx.effect.VisualEffect;
import org.bukkit.entity.Entity;
import org.bukkit.event.player.PlayerToggleFlightEvent;
import org.bukkit.util.Vector;

/**
 * Base multi-jump and mobility mechanic attached to each {@link Hero}, extended by custom
 * kit mobility types (glides, directional launches, dark jumps).
 */
public class DoubleJump {
    protected int maxJumps;
    protected int jumpsUsed;
    protected double xStrength;
    protected double yStrength;
    protected double forwardMomentumKeep;

    // Effects
    protected SoundEffect sound;
    protected VisualEffect effect;

    public DoubleJump(HeroStats.JumpStats stats) {
        if (stats != null) {
            apply(stats);
        }
    }

    public void apply(HeroStats.JumpStats stats) {
        this.maxJumps = stats.maxDoubleJumps();
        this.jumpsUsed = 0;
        this.xStrength = stats.xStrength();
        this.yStrength = stats.yStrength();
        this.forwardMomentumKeep = stats.forwardMomentumKeep();

        this.sound = stats.jumpSound();
        this.effect = stats.jumpEffect();
    }

    public final boolean performJump(Hero hero) {
        if (hero.isRespawning()) return false;
        if (hero.status().blocks(StatusEffects.Restriction.JUMP)) return false;
        if (!canJump(hero)) return false;
        return executeJump(hero);
    }

    protected boolean executeJump(Hero hero) {
        applyVelocity(hero);
        playEffects(hero);
        payCost(hero);
        hero.triggerDoubleJump();
        return true;
    }

    public boolean canJump(Hero hero) {
        return jumpsUsed < maxJumps;
    }

    protected void applyVelocity(Hero hero) {
        Controller controller = hero.getController();
        Vector horizontal = controller.getLocation().getDirection().multiply(xStrength).setY(0);
        double hLen = horizontal.length();
        if (hLen > 1e-6 && forwardMomentumKeep > 0) {
            Vector heading = horizontal.clone().multiply(1.0 / hLen);
            double along = hero.getMeasuredVelocity().setY(0).dot(heading);
            double speed = Math.max(hLen, along * forwardMomentumKeep);
            horizontal = heading.multiply(speed);
        }
        horizontal.setY(yStrength);
        controller.setVelocity(horizontal);
    }

    protected void playEffects(Hero hero) {
        Controller controller = hero.getController();
        if (sound != null) sound.play(controller.getLocation(), controller);
        if (effect != null) effect.play(controller.getLocation());
    }

    protected void payCost(Hero hero) {
        jumpsUsed++;
    }

    public void onLand(Hero hero) {
        resetJumps();
        hero.getController().setAllowFlight(true);
    }

    public void resetJumps() {
        this.jumpsUsed = 0;
    }

    // Launch parameters, exposed for the bot jump-safety projection (reach = x * airtime).
    public double getXStrength() { return xStrength; }
    public double getYStrength() { return yStrength; }

    // Exposed for DashSafety's recovery allowance: a dash that would land over the void is
    // still permitted when a double jump remains to get back onto stage with.
    public int getRemainingJumps() { return maxJumps - jumpsUsed; }

    /**
     * Handles {@link PlayerToggleFlightEvent} for this mobility. Standard double-jump mobilities
     * cancel creative flight and launch; creative-flight mobilities override to allow or deny real flight.
     */
    public void onToggleFlight(Hero hero, PlayerToggleFlightEvent event) {
        event.setCancelled(true);
        performJump(hero);
    }

    public void tick(Hero hero) { }

    /** Called while the hero is eliminated/dormant so independent sub-projectiles (e.g. Defecake) keep resolving. */
    public void tickDormant(Hero hero) { }

    public void onDamageTaken(Hero hero, Entity source, double amount) { }

    public void onKnockbackTaken(Hero hero, Entity source, Vector knockback) { }

    public void onDeath(Hero hero) { }

    public void onOwnerLost(Hero hero) { }
}
