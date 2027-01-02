// Four Eyes as flight plus Blurple fire, replaced by seeking orbs on 2027-01-01 (Will: "not a good concept").
package me.stolyy.heroes.ability.kit.sato;

import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.HeroStats;
import me.stolyy.heroes.hero.mechanics.DoubleJump;
import me.stolyy.heroes.hero.mechanics.StatusEffects;
import me.stolyy.heroes.physics.WallDetection;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import me.stolyy.heroes.vfx.effect.VisualEffect;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.event.player.PlayerToggleFlightEvent;
import org.bukkit.util.Vector;

/**
 * Sato's mobility ({@code mobility.type: satomobility}).
 *
 * <p><b>Blink:</b> once the normal double jumps are used, the next press spends {@code energy_cost}
 * and locks in a direction along his look and a distance, short of any wall. He hangs in place for
 * {@code stall_ms} and is then teleported, arriving with no momentum. All of
 * it is fixed at the press, so nothing he does can stretch the stall or change the direction. A hit
 * with knockback moves him as usual, and he still Blinks when the stall ends, from wherever he is by
 * then. A stun, or anything else that stops him moving, jumping or using abilities, cancels it.
 *
 * <p><b>Flight:</b> {@link FourEyes} gives him creative flight between {@link #startFlight} and
 * {@link #endFlight}, interrupted while he is stunned and for a moment after each knockback.
 */
public class SatoMobility extends DoubleJump {
    private static final float VANILLA_FLY_SPEED = 0.1f;
    private static final double SWEEP_STEP = 0.25;

    /** {@code takeoffSpeed} lifts him off the ground, because the client ends flight while standing. */
    record FlightSpec(float flySpeed, double takeoffSpeed, int knockbackPauseTicks) {}

    private final int energyCost;
    private final double maxDistance;
    private final double minDistance;
    private final int stallTicks;
    private final StatusEffects.Spec stallStatus;
    private final SoundEffect stallSound;
    private final SoundEffect blinkSound;
    private final VisualEffect stallVisual;
    private final VisualEffect landingVisual;
    private final VisualEffect departVisual;
    private final VisualEffect arriveVisual;

    private boolean blinkUsed;
    private Vector blinkPath;
    private int stallTicksLeft;

    private FlightSpec flight;
    private boolean takeoffPending;
    private int flightPauseTicks;

    public SatoMobility(HeroStats.JumpStats stats, ConfigurationSection config) {
        super(stats);
        ConfigurationSection blink = Configs.requireSection(config, "blink");
        this.energyCost = Configs.requireInt(blink, "energy_cost");
        this.maxDistance = Configs.requireDouble(blink, "max_distance");
        this.minDistance = Configs.requireDouble(blink, "min_distance");
        if (!(minDistance > 0 && maxDistance >= minDistance)) {
            throw new IllegalStateException("Sato's Blink needs 0 < min_distance <= max_distance, got "
                    + minDistance + " and " + maxDistance);
        }
        this.stallTicks = (int) Math.round(Configs.requireDouble(blink, "stall_ms") / Heroes.MS_PER_TICK);
        if (stallTicks <= 0) {
            throw new IllegalStateException("Sato's Blink stall_ms must be at least one tick (50), got " + stallTicks + " ticks");
        }
        this.stallStatus = StatusEffects.Spec.fromConfigIndefinite(blink, "stall_status");
        this.stallSound = SoundEffect.optional(blink, "visuals.stall_sound");
        this.blinkSound = SoundEffect.optional(blink, "visuals.blink_sound");
        this.stallVisual = VisualEffect.optional(blink, "visuals.stall_visual");
        this.landingVisual = VisualEffect.optional(blink, "visuals.landing_visual");
        this.departVisual = VisualEffect.optional(blink, "visuals.depart_visual");
        this.arriveVisual = VisualEffect.optional(blink, "visuals.arrive_visual");
    }

    static SatoMobility of(Hero hero) {
        if (hero.getMobility() instanceof SatoMobility mobility) return mobility;
        throw new IllegalStateException("Four Eyes needs mobility.type: satomobility on hero '" + hero.getName() + "'");
    }

    // --- Jump gating ---

    @Override
    public boolean canJump(Hero hero) {
        // Stays true in flight: MovementListener takes flight away from a hero who cannot jump.
        if (isFlightActive()) return true;
        if (isStalling() || areJumpsBlocked()) return false;
        return jumpsUsed < maxJumps || canBlink(hero);
    }

    private boolean canBlink(Hero hero) {
        return !blinkUsed && hero.getEnergy().getCurrentEnergy() >= energyCost;
    }

    @Override
    protected boolean executeJump(Hero hero) {
        return jumpsUsed < maxJumps ? super.executeJump(hero) : startBlink(hero);
    }

    @Override
    public void onLand(Hero hero) {
        // A late ground report must not hand the jumps back while he hangs. Once a hit has knocked him
        // out of the hang he can really land.
        if (isStalling() && hero.status().hasFromSource(this)) return;
        resetJumps();
        syncAllowFlight(hero);
    }

    @Override
    public void resetJumps() {
        super.resetJumps();
        blinkUsed = false;
    }

    /** Written only on a change: every write is sent to the client and would cancel a takeoff it has just started. */
    private void syncAllowFlight(Hero hero) {
        Controller controller = hero.getController();
        boolean allowed = canJump(hero);
        if (controller.getAllowFlight() != allowed) controller.setAllowFlight(allowed);
    }

    @Override
    public void tick(Hero hero) {
        if (hero.isRespawning()) return;
        if (isStalling()) tickStall(hero);
        if (isFlightActive()) tickFlight(hero);
        syncAllowFlight(hero);
    }

    // --- Blink ---

    private boolean isStalling() { return stallTicksLeft > 0; }

    private boolean startBlink(Hero hero) {
        // Anything that would cancel the stall also stops it starting, before any energy is spent.
        if (isRestrainedByOther(hero)) return false;
        Controller controller = hero.getController();
        Location from = controller.getLocation();
        Vector direction = controller.getEyeLocation().getDirection().normalize();
        double distance = destination(controller, direction.clone().multiply(maxDistance)).distance(from);
        if (distance < minDistance) return false;

        if (!StatusEffects.applyTo(controller.getEntity(), stallStatus, this, hero, null)) return false;
        hero.getEnergy().tryConsume(controller, energyCost);
        blinkUsed = true;
        blinkPath = direction.multiply(distance);
        stallTicksLeft = stallTicks;
        syncAllowFlight(hero);
        stallSound.play(from, controller);
        landingVisual.play(destination(controller, blinkPath));
        hero.triggerDoubleJump();
        return true;
    }

    /** Where {@code path} takes him from where he is now, stopping short of walls. */
    private static Location destination(Controller controller, Vector path) {
        LivingEntity entity = controller.getEntity();
        Location from = controller.getLocation();
        Location to = from.clone().add(path);
        Location blocked = WallDetection.sweepClearPath(
                from.getWorld(), from, to, entity.getWidth(), entity.getHeight(), SWEEP_STEP);
        return blocked != null ? blocked : to;
    }

    private void tickStall(Hero hero) {
        if (isRestrainedByOther(hero)) {
            cancelBlink(hero);
            return;
        }
        if (--stallTicksLeft > 0) {
            stallVisual.play(hero.getController().getCenter());
            landingVisual.play(destination(hero.getController(), blinkPath));
            return;
        }
        finishBlink(hero);
    }

    private void finishBlink(Hero hero) {
        Controller controller = hero.getController();
        Location target = destination(controller, blinkPath);
        Location look = controller.getLocation();
        target.setYaw(look.getYaw());
        target.setPitch(look.getPitch());
        cancelBlink(hero);

        departVisual.play(controller.getCenter());
        WallDetection.safeTeleport(controller, target);
        controller.setVelocity(new Vector(0, 0, 0));
        controller.setFallDistance(0f);
        arriveVisual.play(controller.getCenter());
        blinkSound.play(target, controller);
    }

    /** Ends the stall and lets go of him where he is. */
    private void cancelBlink(Hero hero) {
        stallTicksLeft = 0;
        blinkPath = null;
        hero.status().removeFrom(hero, this);
    }

    private boolean isRestrainedByOther(Hero hero) {
        for (StatusEffects.ActiveEffect effect : hero.status().active()) {
            StatusEffects.Spec spec = effect.spec();
            if (effect.source() != this && (spec.hold() || spec.blockMove() || spec.blockJump() || spec.blockAbilities())) {
                return true;
            }
        }
        return false;
    }

    // --- Flight ---

    private boolean isFlightActive() { return flight != null; }

    /** Starts creative flight; a Blink in progress is dropped. */
    void startFlight(Hero hero, FlightSpec spec) {
        if (isStalling()) cancelBlink(hero);
        flight = spec;
        flightPauseTicks = 0;
        takeoffPending = true;

        Controller controller = hero.getController();
        controller.setFlySpeed(spec.flySpeed());
        syncAllowFlight(hero);
        if (controller.isOnGround() && !isFlightSuspended(hero)) {
            controller.setVelocity(controller.getVelocity().setY(spec.takeoffSpeed()));
        }
    }

    /** Ends flight and gives him his double jumps and Blink back, so he is not dropped with no recovery. */
    void endFlight(Hero hero) {
        if (!isFlightActive()) return;
        flight = null;
        takeoffPending = false;
        flightPauseTicks = 0;
        resetJumps();

        Controller controller = hero.getController();
        controller.setFlySpeed(VANILLA_FLY_SPEED);
        // Already a spectator by now, and spectators fly.
        if (hero.isEliminated()) return;
        controller.setFlying(false);
        if (!hero.isRespawning()) syncAllowFlight(hero);
    }

    private boolean isFlightSuspended(Hero hero) {
        return flightPauseTicks > 0
                || hero.status().blocks(StatusEffects.Restriction.MOVE)
                || hero.status().blocks(StatusEffects.Restriction.JUMP);
    }

    private void tickFlight(Hero hero) {
        if (isFlightSuspended(hero)) {
            interruptFlight(hero);
            if (flightPauseTicks > 0) flightPauseTicks--;
            return;
        }
        if (takeoffPending && !hero.getController().isOnGround()) {
            takeoffPending = false;
            // The server refuses to start flight for a player who is not allowed to fly.
            syncAllowFlight(hero);
            hero.getController().setFlying(true);
        }
    }

    /** Drops him out of flight; if he was flying, it comes back by itself once nothing suspends it. */
    private void interruptFlight(Hero hero) {
        if (!hero.getController().isFlying()) return;
        hero.getController().setFlying(false);
        takeoffPending = true;
    }

    @Override
    public void onToggleFlight(Hero hero, PlayerToggleFlightEvent event) {
        if (!isFlightActive()) {
            super.onToggleFlight(hero, event);
            return;
        }
        if (event.isFlying() && isFlightSuspended(hero)) event.setCancelled(true);
    }

    @Override
    public void onKnockbackTaken(Hero hero, Entity source, Vector knockback) {
        if (!isFlightActive() || knockback.lengthSquared() < 1e-6) return;
        interruptFlight(hero);
        flightPauseTicks = flight.knockbackPauseTicks();
    }

    // --- Cleanup ---

    @Override
    public void onDeath(Hero hero) {
        super.onDeath(hero);
        teardown(hero);
    }

    @Override
    public void onOwnerLost(Hero hero) {
        super.onOwnerLost(hero);
        teardown(hero);
    }

    private void teardown(Hero hero) {
        if (isStalling()) cancelBlink(hero);
        endFlight(hero);
        resetJumps();
    }
}
