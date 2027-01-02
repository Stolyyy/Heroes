package me.stolyy.heroes.hero.mechanics;

import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.HeroStats;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import me.stolyy.heroes.vfx.effect.VisualEffect;
import org.bukkit.Bukkit;
import org.bukkit.entity.Entity;
import org.bukkit.event.player.PlayerToggleFlightEvent;
import org.bukkit.util.Vector;

import java.util.HashSet;
import java.util.Set;

/**
 * Base multi-jump and mobility mechanic attached to each {@link Hero}, extended by custom
 * kit mobility types (glides, directional launches, dark jumps).
 */
public class DoubleJump {
    protected int maxJumps;
    protected int jumpsUsed;
    protected double xStrength;
    protected double yStrength;
    protected double momentumCarry;
    private final Set<Object> jumpBlockers = new HashSet<>();

    // Effects
    protected SoundEffect sound;
    protected VisualEffect effect;

    private int lastJumpTick = Integer.MIN_VALUE;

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
        this.momentumCarry = stats.momentumCarry();

        this.sound = stats.jumpSound();
        this.effect = stats.jumpEffect();
    }

    public final boolean performJump(Hero hero) {
        if (hero.isRespawning()) return false;
        if (!jumpBlockers.isEmpty()) return false;
        if (hero.status().blocks(StatusEffects.Restriction.JUMP)) return false;
        if (!canJump(hero) || !executeJump(hero)) return false;
        lastJumpTick = Bukkit.getCurrentTick();
        return true;
    }

    /** Whether a double jump, or the move that replaces it, was used within the last {@code ticks} ticks. */
    public final boolean jumpedWithin(int ticks) {
        return (long) Bukkit.getCurrentTick() - lastJumpTick < ticks;
    }

    /** Blocks double-jumping for {@code key} until {@link #unblockJumps} is called. */
    public void blockJumps(Hero hero, Object key) {
        jumpBlockers.add(key);
        if (hero.getController() != null) {
            hero.getController().setAllowFlight(false);
        }
    }

    /** Releases a double-jump block held by {@code key}, restoring flight toggle if jumps remain. */
    public void unblockJumps(Hero hero, Object key) {
        jumpBlockers.remove(key);
        if (jumpBlockers.isEmpty() && hero.getController() != null
                && !hero.isEliminated() && !hero.isRespawning() && canJump(hero)) {
            hero.getController().setAllowFlight(true);
        }
    }

    public boolean areJumpsBlocked() {
        return !jumpBlockers.isEmpty();
    }

    protected boolean executeJump(Hero hero) {
        applyVelocity(hero);
        playEffects(hero);
        payCost(hero);
        hero.triggerDoubleJump();
        return true;
    }

    public boolean canJump(Hero hero) {
        return jumpBlockers.isEmpty() && jumpsUsed < maxJumps;
    }

    protected void applyVelocity(Hero hero) {
        Controller controller = hero.getController();
        // The velocity he already carries (a launch or knockback, not his own running) plus the jump along his
        // look direction; the upward part is always exactly y_strength.
        Vector jump = controller.getVelocity().multiply(momentumCarry)
                .add(controller.getLocation().getDirection().multiply(xStrength));
        jump.setY(yStrength);
        controller.setVelocity(jump);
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
        if (jumpBlockers.isEmpty()) {
            hero.getController().setAllowFlight(true);
        }
    }

    public void resetJumps() {
        this.jumpsUsed = 0;
    }

    /** Gives him one jump if he has none left. */
    public void restoreJumpIfSpent(Hero hero) {
        if (jumpsUsed < maxJumps) return;
        jumpsUsed = maxJumps - 1;
        if (jumpBlockers.isEmpty()) hero.getController().setAllowFlight(true);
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

    public void onDeath(Hero hero) {
        jumpBlockers.clear();
    }

    public void onOwnerLost(Hero hero) {
        jumpBlockers.clear();
    }
}
