package me.stolyy.heroes.ability.kit.pochita;

import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.ability.Ability;
import me.stolyy.heroes.ability.AbilityType;
import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.hero.mechanics.StatusEffects;
import me.stolyy.heroes.physics.Interactions;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import me.stolyy.heroes.vfx.effect.VisualEffect;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.Vector;

import java.util.Optional;

/**
 * Pokita's secondary, and the ult of his test variant Pokita1: one press starts a rush that runs for {@code active_duration}, steered by his
 * aim every tick. Knockback taken during it shoves him off line and fades by {@code push_decay}.
 * The rush itself hits nobody: every tick it throws out chains ({@link ChainSwarm}) that fly his way
 * and push whoever they touch at their own speed.
 *
 * <p>Only one rush runs at a time: a rush in the ult slot ends one from the secondary, and the secondary
 * can't start during it.
 */
public class ChainRev extends BaseAbility {
    private final double speed;
    private final double groundedSpeed;
    private final double maxClimb;
    private final double airbornePitch;
    private final double knockbackTakenMult;
    private final double pushDecay;
    private final int loopSoundInterval;

    private final long damageWindowMs;
    private final double damageTakenMult;
    private long lastDamageDealtMs;
    private boolean damageWindowOpen;
    private final SoundEffect activationSound;
    private final SoundEffect activeSound;
    private final SoundEffect hitSound;
    private final VisualEffect trailVisual;
    private final ChainSwarm chains;

    private boolean revActive = false;
    private final Vector push = new Vector();
    private int ticksSinceLoopSound = 0;

    /** The rush part of his velocity this tick, and the unit direction he aims it along. */
    private record Rush(Vector direction, Vector velocity) {}

    public ChainRev(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.speed = Configs.requireDouble(this.config, "speed");
        this.groundedSpeed = Configs.requireDouble(this.config, "grounded_speed");
        this.maxClimb = Configs.requireDouble(this.config, "max_climb");
        if (maxClimb <= 0) {
            throw new IllegalStateException("ChainRev max_climb must be > 0, got " + maxClimb);
        }
        this.airbornePitch = Configs.requireDouble(this.config, "airborne_pitch");
        this.knockbackTakenMult = Configs.requireDouble(this.config, "knockback_taken_mult");
        this.pushDecay = Configs.requireDouble(this.config, "push_decay");
        if (pushDecay < 0 || pushDecay >= 1) {
            throw new IllegalStateException("ChainRev push_decay must be in [0, 1), got " + pushDecay);
        }
        this.damageWindowMs = Configs.requireLong(this.config, "damage_window_ms");
        this.damageTakenMult = Configs.requireDouble(this.config, "damage_taken_mult");
        this.loopSoundInterval = Configs.requireInt(this.config, "loop_sound_interval");
        this.activationSound = new SoundEffect(Configs.requireSection(this.config, "visuals.activation_sound"));
        this.activeSound = new SoundEffect(Configs.requireSection(this.config, "visuals.active_sound"));
        this.hitSound = new SoundEffect(Configs.requireSection(this.config, "visuals.hit_sound"));
        this.trailVisual = new VisualEffect(Configs.requireSection(this.config, "visuals.trail_visual"));
        this.chains = new ChainSwarm(
                Configs.requireSection(this.config, "chains"),
                Configs.requireSection(this.config, "visuals.chain_display"),
                new VisualEffect(Configs.requireSection(this.config, "visuals.chain_visual")),
                maxClimb,
                this::strike);
    }

    @Override
    protected boolean canUse(Hero hero) {
        return getType() == AbilityType.SMASH ? !revActive : running(hero).isEmpty();
    }

    /** The hero's rush that is running, whichever slot it is in. */
    static Optional<ChainRev> running(Hero hero) {
        return hero.getAbilities().stream()
                .filter(ChainRev.class::isInstance)
                .map(ChainRev.class::cast)
                .filter(rush -> rush.revActive)
                .findFirst();
    }

    @Override
    public void perform(Hero hero) {
        running(hero).ifPresent(rush -> rush.cancelRev(hero));
        revActive = true;
        ticksSinceLoopSound = 0;
        push.zero();
        hero.getAttributes().addKnockbackTakenMultiplier(this, knockbackTakenMult);
        activationSound.play(hero.getController().getLocation(), hero.getController());
        chains.prepare(hero);
        drive(hero);
    }

    @Override
    public void onJabHit(Hero hero, LivingEntity victim) {
        if (hero.getCombat().getDamage() > 0) openDamageWindow(hero);
    }

    @Override
    public void onAbilityHit(Hero hero, Ability ability, LivingEntity victim) {
        if (ability.getDamage() > 0) openDamageWindow(hero);
    }

    @Override
    public void onKnockbackTaken(Hero hero, Entity source, Vector knockback) {
        if (revActive) push.add(knockback);
    }

    private void openDamageWindow(Hero hero) {
        lastDamageDealtMs = System.currentTimeMillis();
        if (damageWindowOpen) return;
        damageWindowOpen = true;
        hero.getAttributes().addDamageTakenMultiplier(this, damageTakenMult);
    }

    private void closeDamageWindow(Hero hero) {
        if (!damageWindowOpen) return;
        damageWindowOpen = false;
        hero.getAttributes().removeDamageTakenModifier(this);
    }

    @Override
    protected void onTick(Hero hero) {
        chains.tick(hero);
        if (damageWindowOpen && System.currentTimeMillis() - lastDamageDealtMs > damageWindowMs) {
            closeDamageWindow(hero);
        }
        if (!revActive) return;

        if (!cooldown.isInUse()) {
            endRev(hero);
            return;
        }
        // Stunned, held or grabbed: the rush's per-tick velocity writes would drag him out of it.
        if (hero.status().blocks(StatusEffects.Restriction.MOVE)
                || hero.status().blocks(StatusEffects.Restriction.ABILITIES)) {
            cancelRev(hero);
            return;
        }

        Rush rush = drive(hero);
        chains.spawn(hero, rush.direction());

        ticksSinceLoopSound++;
        if (ticksSinceLoopSound >= loopSoundInterval) {
            ticksSinceLoopSound = 0;
            activeSound.play(hero.getController().getLocation(), hero.getController());
        }
        trailVisual.play(hero.getController().getCenter());
    }

    /** Writes this tick's velocity, the rush along his aim plus the fading push, then decays the push. */
    private Rush drive(Hero hero) {
        Rush rush = aimRush(hero);
        hero.getController().setVelocity(rush.velocity().clone().add(push));
        push.multiply(pushDecay);
        return rush;
    }

    private Rush aimRush(Hero hero) {
        Location loc = hero.getController().getLocation();
        if (hero.getController().isOnGround() && loc.getPitch() > -airbornePitch) {
            double yaw = Math.toRadians(loc.getYaw());
            Vector flat = new Vector(-Math.sin(yaw), 0, Math.cos(yaw));
            return new Rush(flat, flat.clone().multiply(groundedSpeed));
        }
        Vector aim = loc.getDirection();
        return new Rush(aim, ChainSwarm.capClimb(aim.clone().multiply(speed), maxClimb));
    }

    /** One chain landing: its damage, and exactly {@code velocity} whatever the victim's health or weight. */
    private void strike(Hero hero, LivingEntity victim, Vector velocity) {
        hitSound.play(victim.getEyeLocation(), hero.getController());
        // Magnitude KB_DIVISOR along the raw (unnormalised) direction comes out as exactly
        // velocity. Static and non-additive, but mitigated so the victim's knockback-taken
        // multiplier still applies: knockback-immune and held victims are not pushed.
        hit(hero, victim)
                .damage(damage)
                .knockback(Interactions.KB_DIVISOR)
                .direction(velocity)
                .processDirection(false)
                .staticKnockback()
                .useMitigation(true)
                .useDealtMultiplier(false)
                .execute();
    }

    /** Ends the rush and starts its cooldown. Chains already out keep flying. */
    public void cancelRev(Hero hero) {
        if (!revActive) return;
        endRev(hero);
        if (cooldown.isInUse()) cooldown.reset();
    }

    private void endRev(Hero hero) {
        revActive = false;
        push.zero();
        hero.getAttributes().removeKnockbackTakenModifier(this);
    }

    @Override
    public void onDeath(Hero hero) {
        super.onDeath(hero);
        chains.clear();
        closeDamageWindow(hero);
        if (revActive) {
            endRev(hero);
            if (hero.getController() != null) {
                hero.getController().setVelocity(new Vector(0, 0, 0));
            }
        }
    }

    @Override
    public void onOwnerLost(Hero hero) {
        super.onOwnerLost(hero);
        chains.clear();
        closeDamageWindow(hero);
        if (revActive) endRev(hero);
    }
}
