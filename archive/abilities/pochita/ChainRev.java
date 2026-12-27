package me.stolyy.heroes.ability.kit.pochita;

import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.ability.Ability;
import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.hero.mechanics.StatusEffects;
import me.stolyy.heroes.physics.Hitbox;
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

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Pokita's primary: one press starts a rush that runs for {@code active_duration}, steered by his
 * aim every tick. Knockback taken during it shoves him off line and fades by {@code push_decay};
 * enemies in the saw are carried along in front of him and hit once per {@code hit_interval}.
 */
public class ChainRev extends BaseAbility {
    private final int hitIntervalTicks;

    private final double speed;
    private final double groundedSpeed;
    private final double airbornePitch;
    private final double knockbackTakenMult;
    private final double pushDecay;
    private final boolean carryVictims;
    private final double carryDistance;
    private final double carryPull;
    private final int loopSoundInterval;

    private final long damageWindowMs;
    private final double damageTakenMult;
    private long lastDamageDealtMs;
    private boolean damageWindowOpen;
    private final SoundEffect activationSound;
    private final SoundEffect activeSound;
    private final SoundEffect hitSound;
    private final VisualEffect trailVisual;

    private boolean revActive = false;
    private Hitbox saw;
    private final Vector push = new Vector();
    private final Map<UUID, Integer> lastHitTick = new HashMap<>();
    private int revTicks = 0;
    private int ticksSinceLoopSound = 0;

    /** The rush part of his velocity this tick, and the unit direction it travels along. */
    private record Rush(Vector direction, Vector velocity) {}

    public ChainRev(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.hitIntervalTicks = Configs.requireInt(this.config, "hit_interval");
        this.speed = Configs.requireDouble(this.config, "speed");
        this.groundedSpeed = Configs.requireDouble(this.config, "grounded_speed");
        this.airbornePitch = Configs.requireDouble(this.config, "airborne_pitch");
        this.knockbackTakenMult = Configs.requireDouble(this.config, "knockback_taken_mult");
        this.pushDecay = Configs.requireDouble(this.config, "push_decay");
        if (pushDecay < 0 || pushDecay >= 1) {
            throw new IllegalStateException("ChainRev push_decay must be in [0, 1), got " + pushDecay);
        }
        this.carryVictims = Configs.requireBoolean(this.config, "carry_victims");
        this.carryDistance = this.carryVictims ? Configs.requireDouble(this.config, "carry_distance") : 0.0;
        this.carryPull = this.carryVictims ? Configs.requireDouble(this.config, "carry_pull") : 0.0;
        this.damageWindowMs = Configs.requireLong(this.config, "damage_window_ms");
        this.damageTakenMult = Configs.requireDouble(this.config, "damage_taken_mult");
        this.loopSoundInterval = Configs.requireInt(this.config, "loop_sound_interval");
        this.activationSound = new SoundEffect(Configs.requireSection(this.config, "visuals.activation_sound"));
        this.activeSound = new SoundEffect(Configs.requireSection(this.config, "visuals.active_sound"));
        this.hitSound = new SoundEffect(Configs.requireSection(this.config, "visuals.hit_sound"));
        this.trailVisual = new VisualEffect(Configs.requireSection(this.config, "visuals.trail_visual"));
    }

    @Override
    protected boolean canUse(Hero hero) {
        return !revActive;
    }

    @Override
    public void perform(Hero hero) {
        revActive = true;
        revTicks = 0;
        ticksSinceLoopSound = 0;
        push.zero();
        lastHitTick.clear();
        hero.getAttributes().addKnockbackTakenMultiplier(this, knockbackTakenMult);
        activationSound.play(hero.getController().getLocation(), hero.getController());

        LivingEntity self = hero.getController().getEntity();
        saw = Hitbox.sphere(hero.getController().getCenter(), radius)
                .exclude(self)
                .excludeTeammates(self)
                .filter(victim -> PracticeManager.isWithinPracticeBounds(hero, victim.getLocation()));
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

        revTicks++;
        Rush rush = drive(hero);
        Location center = hero.getController().getCenter();
        for (LivingEntity victim : saw.moveTo(center).get()) {
            if (carryVictims) {
                carry(hero, victim, center, rush);
            } else {
                strike(hero, victim, rush);
            }
        }

        ticksSinceLoopSound++;
        if (ticksSinceLoopSound >= loopSoundInterval) {
            ticksSinceLoopSound = 0;
            activeSound.play(hero.getController().getLocation(), hero.getController());
        }
        trailVisual.play(center);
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
        return new Rush(aim, aim.clone().multiply(speed));
    }

    /** Non-carry rush hit: deals damage and static knockback per {@code hit_interval} ticks. */
    private void strike(Hero hero, LivingEntity victim, Rush rush) {
        Integer last = lastHitTick.get(victim.getUniqueId());
        if (last != null && revTicks - last < hitIntervalTicks) return;
        lastHitTick.put(victim.getUniqueId(), revTicks);
        hitSound.play(victim.getEyeLocation(), hero.getController());
        hit(hero, victim)
                .damage(damage)
                .knockback(knockback)
                .direction(rush.direction())
                .staticKnockback()
                .execute();
    }

    /**
     * Gives a victim in the saw his rush velocity plus a capped pull toward the point
     * {@code carry_distance} ahead of him, every tick, so they ride in front of the saw; every
     * {@code hit_interval} ticks the same interaction also deals the rush's damage.
     */
    private void carry(Hero hero, LivingEntity victim, Location center, Rush rush) {
        Vector front = center.toVector().add(rush.direction().clone().multiply(carryDistance));
        Vector pull = front.subtract(victim.getBoundingBox().getCenter());
        if (pull.length() > carryPull) pull.normalize().multiply(carryPull);
        Vector carryVelocity = rush.velocity().clone().add(pull);

        Integer last = lastHitTick.get(victim.getUniqueId());
        Interactions.InteractionBuilder interaction;
        if (last == null || revTicks - last >= hitIntervalTicks) {
            lastHitTick.put(victim.getUniqueId(), revTicks);
            hitSound.play(victim.getEyeLocation(), hero.getController());
            interaction = hit(hero, victim).damage(damage);
        } else {
            interaction = Interactions.on(hero.getController().getEntity(), victim).abilityName(getName());
        }
        // Magnitude KB_DIVISOR along the raw (unnormalised) direction comes out as exactly
        // carryVelocity. Static and non-additive, but mitigated so the victim's knockback-taken
        // multiplier still applies: knockback-immune and held victims are not carried.
        interaction.knockback(Interactions.KB_DIVISOR)
                .direction(carryVelocity)
                .processDirection(false)
                .staticKnockback()
                .useMitigation(true)
                .useDealtMultiplier(false)
                .execute();
    }

    public boolean isActive() {
        return revActive;
    }

    public void cancelRev(Hero hero) {
        if (!revActive) return;
        endRev(hero);
        if (cooldown.isInUse()) cooldown.reset();
    }

    private void endRev(Hero hero) {
        revActive = false;
        push.zero();
        lastHitTick.clear();
        hero.getAttributes().removeKnockbackTakenModifier(this);
    }

    @Override
    public void onDeath(Hero hero) {
        super.onDeath(hero);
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
        closeDamageWindow(hero);
        if (revActive) endRev(hero);
    }
}
