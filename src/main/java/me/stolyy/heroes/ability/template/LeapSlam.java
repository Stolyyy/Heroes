package me.stolyy.heroes.ability.template;

import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import me.stolyy.heroes.vfx.effect.VisualEffect;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiConsumer;

/**
 * Leap-and-slam template: after {@code launch_delay_ticks} (0 launches at the press) the caster is launched along the aim,
 * after {@code descent_delay_ticks} more he is driven down along the aim, a sphere of
 * {@code radius} around him hits each enemy once on the way down (spiking them downward), and a
 * child {@link Shockwave} ({@code shockwave:} section) fires where he lands.
 *
 * <p>Kits extend it through the hooks: {@link #onLeapStart} and {@link #onCycleStart} at the
 * start of the leap and of each cycle, {@link #onLaunch} at each launch, {@link #onRiseTick}
 * every tick between launch and descent, {@link #skipsDescent} to end the leap at the top instead of slamming,
 * {@link #sweepsDescent} to hit everything along the way down, {@link #onDescentTick} every tick of the descent,
 * {@link #repeatsAfterLanding} to run another cycle, and {@link #onLeapEnd} on any end.
 */
public abstract class LeapSlam extends CompositeAbility {
    private final int launchDelayTicks;
    private final double launchHorizontalStrength;
    private final double launchVerticalStrength;
    private final int descentDelayTicks;
    private final double descentHorizontalStrength;
    private final double descentVerticalStrength;

    private final @Nullable Shockwave landingShockwave;

    private final SoundEffect activationSound;
    private final SoundEffect launchSound;
    private final SoundEffect descentSound;
    private final SoundEffect hitSound;
    private final VisualEffect launchVisual;
    private final VisualEffect descentVisual;
    private final VisualEffect hitVisual;

    private boolean isActive = false;
    private boolean waitingForLaunch = false;
    private int launchDelayCounter = 0;
    private boolean isDescending = false;
    private boolean waitingForDescent = false;
    private int ticksSinceLaunch = 0;
    private Vector lastDescentDirection = new Vector(0, -1, 0);
    private int descentTicks = 0;
    private Location descentSweepFrom;
    private final Map<UUID, Long> descentHitHistory = new HashMap<>();

    protected LeapSlam(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);

        this.launchDelayTicks = Configs.requireInt(this.config, "launch_delay_ticks");
        this.launchHorizontalStrength = Configs.requireDouble(this.config, "launch_horizontal_strength");
        this.launchVerticalStrength = Configs.requireDouble(this.config, "launch_vertical_strength");
        this.descentDelayTicks = Configs.requireInt(this.config, "descent_delay_ticks");
        this.descentHorizontalStrength = Configs.requireDouble(this.config, "descent_horizontal_strength");
        this.descentVerticalStrength = Configs.requireDouble(this.config, "descent_vertical_strength");

        this.landingShockwave = usesCustomLanding()
                ? null
                : addChild(new Shockwave(Configs.requireSection(this.config, "shockwave"), skin, getType()));

        this.activationSound = new SoundEffect(Configs.requireSection(this.config, "visuals.activation_sound"));
        this.launchSound = SoundEffect.optional(this.config, "visuals.launch_sound");
        this.descentSound = SoundEffect.optional(this.config, "visuals.descent_sound");
        this.hitSound = new SoundEffect(Configs.requireSection(this.config, "visuals.hit_sound"));
        this.launchVisual = VisualEffect.optional(this.config, "visuals.launch_visual");
        this.descentVisual = VisualEffect.optional(this.config, "visuals.descent_visual");
        this.hitVisual = VisualEffect.optional(this.config, "visuals.hit_visual");
    }

    /** Called once per cast before the first cycle starts. */
    protected void onLeapStart(Hero hero) {}

    /** Called at the start of every cycle, before its launch delay. */
    protected void onCycleStart(Hero hero) {}

    /** Called when the caster is launched, with the velocity he was given. */
    protected void onLaunch(Hero hero, Vector launchVelocity) {}

    /** Called every tick from the launch tick until the descent starts (or the leap ends at the top). */
    protected void onRiseTick(Hero hero) {}

    /**
     * False to keep rising until the kit calls {@link #startDescent} or ends the leap itself, instead of descending
     * {@code descent_delay_ticks} after the launch.
     */
    protected boolean descendsAutomatically() {
        return true;
    }

    /** Starts the descent now, from a leap that has launched and is not descending yet. */
    protected final void startDescent(Hero hero) {
        if (!isRising()) throw new IllegalStateException(getName() + " can only start its descent while rising");
        waitingForDescent = false;
        beginDescent(hero);
    }

    /** True to end the leap when the descent would start, with no descent and no landing shockwave. */
    protected boolean skipsDescent(Hero hero) {
        return false;
    }

    /**
     * True to test the whole path travelled since the last check instead of a sphere where the caster is now, so a
     * fast descent cannot pass over anyone between two ticks. The stretch that ends in the landing is tested by the
     * landing itself, through {@link #onLandingContact}.
     */
    protected boolean sweepsDescent() {
        return false;
    }

    /** Called every tick of the descent, before its hit check, with the ticks since it started. */
    protected void onDescentTick(Hero hero, int ticksDescending) {}

    /** Called for each enemy met on the last stretch of a swept descent, just before the landing resolves. */
    protected void onLandingContact(Hero hero, LivingEntity victim, Vector descentDirection) {
        spike(hero, victim);
    }

    /** True to start another cycle after a landing; otherwise the leap ends there. */
    protected boolean repeatsAfterLanding(Hero hero) {
        return false;
    }

    /** True to bypass the child {@link Shockwave} and handle landing in {@link #onCustomLanding}. */
    protected boolean usesCustomLanding() {
        return false;
    }

    /** Computes launch velocity from aim direction; kits can override (e.g. sneak quick-pop). */
    protected Vector resolveLaunchVelocity(Hero hero, Vector aimDirection) {
        Vector launchVelocity = aimDirection.clone().multiply(launchHorizontalStrength);
        launchVelocity.setY(launchVerticalStrength);
        return launchVelocity;
    }

    /**
     * Called when a victim is hit during descent. Return {@code true} if the subclass consumed
     * the contact and terminated the descent (e.g. midair AoE pop + bounce).
     */
    protected boolean onDescentHitCustom(Hero hero, LivingEntity victim, Vector descentDirection,
                                         Map<UUID, Long> descentHits) {
        return false;
    }

    /** Called on ground landing when {@link #usesCustomLanding()} returns {@code true}. */
    protected void onCustomLanding(Hero hero, Location landingLoc, Vector descentDirection,
                                   Map<UUID, Long> descentHits) {}

    /** Ends the current active leap immediately from a subclass hook. */
    protected final void finishLeapEarly(Hero hero) {
        endLeap(hero);
    }

    /** Called once whenever an active leap ends: last landing, skipped descent, death or owner loss. */
    protected void onLeapEnd(Hero hero) {}

    @Override
    protected final void onCompositeDeath(Hero hero) {
        endLeap(hero);
    }

    @Override
    protected final void onCompositeOwnerLost(Hero hero) {
        endLeap(hero);
    }

    @Override
    public void perform(Hero hero) {
        isActive = true;
        descentHitHistory.clear();

        onLeapStart(hero);
        activationSound.play(hero.getController());

        startCycle(hero);
    }

    private void startCycle(Hero hero) {
        if (!isActive) return;

        onCycleStart(hero);
        isDescending = false;
        descentHitHistory.clear();

        if (launchDelayTicks <= 0) {
            beginLaunch(hero);
            return;
        }
        waitingForLaunch = true;
        launchDelayCounter = launchDelayTicks;
    }

    private void beginLaunch(Hero hero) {
        Location loc = hero.getController().getLocation();
        Vector direction = loc.getDirection().normalize();

        Vector launchVelocity = resolveLaunchVelocity(hero, direction);
        hero.getController().setVelocity(launchVelocity);
        onLaunch(hero, launchVelocity.clone());

        launchSound.play(loc, hero.getController());
        launchVisual.play(loc, direction);

        waitingForDescent = true;
        ticksSinceLaunch = 0;
    }

    /** The velocity a descent starting now would have, along the caster's current aim. */
    protected final Vector descentVelocity(Hero hero) {
        Vector velocity = hero.getController().getLocation().getDirection().normalize().multiply(descentHorizontalStrength);
        velocity.setY(-descentVerticalStrength);
        return velocity;
    }

    private void beginDescent(Hero hero) {
        isDescending = true;
        descentTicks = 0;
        descentSweepFrom = hero.getController().getCenter();

        Location loc = hero.getController().getLocation();
        Vector descentVelocity = descentVelocity(hero);
        lastDescentDirection = descentVelocity.lengthSquared() > 1e-6
                ? descentVelocity.clone().normalize()
                : new Vector(0, -1, 0);
        hero.getController().setVelocity(descentVelocity);

        descentSound.play(loc, hero.getController());
        descentVisual.play(loc, new Vector(0, -1, 0));
    }

    @Override
    protected final void onCompositeTick(Hero hero) {
        if (!isActive) return;

        if (waitingForLaunch) {
            launchDelayCounter--;
            if (launchDelayCounter <= 0) {
                waitingForLaunch = false;
                beginLaunch(hero);
            }
        }

        if (waitingForDescent) {
            ticksSinceLaunch++;
            if (ticksSinceLaunch >= descentDelayTicks && descendsAutomatically()) {
                waitingForDescent = false;
                if (skipsDescent(hero)) {
                    endLeap(hero);
                    return;
                }
                beginDescent(hero);
            } else {
                onRiseTick(hero);
            }
        }

        if (isDescending) {
            onDescentTick(hero, ++descentTicks);
            if (!sweepsDescent() || !hero.getController().isOnGround()) checkDescentHitbox(hero, this::onDescentHit);
            // Landing is reported on the change from air to ground, so a descent that starts on the ground (a ledge
            // caught him during the rise) would never end and would keep the leap active.
            if (hero.getController().isOnGround()) onLand(hero);
        }
    }

    private void checkDescentHitbox(Hero hero, BiConsumer<Hero, LivingEntity> onContact) {
        LivingEntity entity = hero.getController().getEntity();
        Location center = hero.getController().getCenter();
        Hitbox hitbox = sweepsDescent()
                ? Hitbox.sweptSphere(descentSweepFrom, center, radius)
                : Hitbox.sphere(center, radius);
        descentSweepFrom = center;

        hitbox
                .exclude(entity)
                .excludeTeammates(entity)
                .filter(victim -> PracticeManager.isWithinPracticeBounds(hero, victim.getLocation()))
                .shareHitHistory(descentHitHistory)
                .onHit((victim, loc) -> onContact.accept(hero, victim))
                .check();
    }

    private void onDescentHit(Hero hero, LivingEntity victim) {
        if (!isDescending) return;
        if (onDescentHitCustom(hero, victim, lastDescentDirection.clone(), descentHitHistory)) {
            return;
        }
        spike(hero, victim);
    }

    private void spike(Hero hero, LivingEntity victim) {
        playHitFeedback(hero, victim);

        Vector downward = new Vector(0, -1, 0);
        hit(hero, victim).damage(damage).knockback(knockback).direction(downward).execute();
    }

    /** Plays {@code visuals.hit_sound} and {@code visuals.hit_visual} on a victim. */
    protected final void playHitFeedback(Hero hero, LivingEntity victim) {
        hitSound.play(victim.getEyeLocation(), hero.getController());
        hitVisual.play(victim.getEyeLocation());
    }

    @Override
    public void onLand(Hero hero) {
        if (!isActive || !isDescending) return;

        if (sweepsDescent()) {
            checkDescentHitbox(hero, (h, victim) -> onLandingContact(h, victim, lastDescentDirection.clone()));
            // One of those hits can win the match, which tears the leap down before it has landed.
            if (!isDescending) return;
        }

        isDescending = false;
        if (landingShockwave != null) {
            landingShockwave.perform(hero, new HashMap<>(descentHitHistory));
        } else {
            onCustomLanding(hero, hero.getController().getLocation(),
                    lastDescentDirection.clone(), new HashMap<>(descentHitHistory));
        }

        if (repeatsAfterLanding(hero)) {
            startCycle(hero);
        } else {
            endLeap(hero);
        }
    }

    private void endLeap(Hero hero) {
        if (!isActive) return;

        isActive = false;
        waitingForLaunch = false;
        launchDelayCounter = 0;
        isDescending = false;
        waitingForDescent = false;
        ticksSinceLaunch = 0;
        descentHitHistory.clear();

        onLeapEnd(hero);
    }

    public boolean isActive() {
        return isActive;
    }

    protected final boolean isDescending() {
        return isDescending;
    }

    /** Launched, and not descending yet. */
    protected final boolean isRising() {
        return waitingForDescent;
    }

    protected final int ticksSinceLaunch() {
        return ticksSinceLaunch;
    }

    protected final int descentDelayTicks() {
        return descentDelayTicks;
    }
}
