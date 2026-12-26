package me.stolyy.heroes.ability.template;

import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.ability.AbilityType;
import me.stolyy.heroes.game.PracticeArena;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.mechanics.StatusEffects;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.physics.Interactions;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import me.stolyy.heroes.vfx.effect.VisualEffect;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;

/**
 * Frustum-cone blast template supporting optional multi-tick lingering detection and ring/cone
 * particle visuals.
 */
public class Cone extends BaseAbility {
    protected double range;
    // Frustum option: the cone starts this wide at the caster instead of tapering to a point —
    // point-apex cones make close-range hits feel like threading a needle. 0 = classic cone.
    protected double minRadius;
    protected double spacing;
    protected boolean piercesWalls;

    protected SoundEffect activationSound, hitSound, loopSound;
    protected VisualEffect coneVisual, ringVisual, hitVisual;
    protected final @Nullable StatusEffects.Spec hitStatus;
    protected final long hitIntervalMs;

    // Linger (active_duration > 0): the cone keeps checking for this many ticks, following the
    // caster's aim. When hit_interval_ticks == 0, each victim is hit at most once per cast; when
    // > 0, each victim can be re-hit every hit_interval_ticks. Visuals either replay once via
    // replay_delay_ticks (repeat_interval_ticks == 0) or repeat periodically while lingering.
    private Hitbox lingerHitbox;
    private Vector lingerDirection;
    private int lingerTicksLeft;
    private int replayTicksLeft;
    private int repeatTickCounter;
    private int loopSoundTickCounter;
    private final int replayDelayTicks;
    // replay_at_cast: the one-shot replay is drawn where the cast was, not where the caster is now.
    private final boolean replayAtCast;
    private Location castOrigin;
    private Vector castDirection;
    // fire_from_press: the cone comes out where the caster stood and aimed when the ability was pressed, and
    // its lingering hitbox stays there, instead of both following the caster through the windup and the linger.
    private final boolean fireFromPress;
    private Location pressOrigin;
    private final int repeatIntervalTicks;
    private final int loopSoundInterval;

    public Cone(ConfigurationSection config, HeroSkin skin) {
        this(config, skin, null);
    }

    protected Cone(ConfigurationSection config, HeroSkin skin, AbilityType explicitType) {
        super(config, skin, explicitType);
        this.range = Configs.orTemplate(this.config, "range", "cone.range");
        this.minRadius = Configs.orTemplate(this.config, "min_radius", "cone.min_radius");
        this.spacing = Configs.orTemplate(this.config, "visuals.spacing", "cone.spacing");
        if (!Double.isFinite(this.spacing) || this.spacing <= 0) {
            throw new IllegalArgumentException("Cone visuals.spacing must be > 0, got " + this.spacing);
        }
        this.piercesWalls = Configs.orTemplateBoolean(this.config, "pierces_walls", "cone.pierces_walls");
        this.hitIntervalMs = Configs.orTemplateInt(this.config, "hit_interval_ticks", "cone.hit_interval_ticks")
                * Heroes.MS_PER_TICK;
        this.replayDelayTicks = Configs.orTemplateInt(this.config, "visuals.replay_delay_ticks", "cone.replay_delay_ticks");
        this.replayAtCast = Configs.orTemplateBoolean(this.config, "visuals.replay_at_cast", "cone.replay_at_cast");
        this.fireFromPress = Configs.orTemplateBoolean(this.config, "fire_from_press", "cone.fire_from_press");
        this.repeatIntervalTicks = Configs.orTemplateInt(this.config, "visuals.repeat_interval_ticks", "cone.repeat_interval_ticks");
        this.loopSoundInterval = Configs.orTemplateInt(this.config, "visuals.loop_sound_interval", "cone.loop_sound_interval");

        this.activationSound = SoundEffect.optional(this.config, "visuals.activation_sound");
        this.hitSound = SoundEffect.optional(this.config, "visuals.hit_sound");
        this.loopSound = SoundEffect.optional(this.config, "visuals.loop_sound");

        this.coneVisual = VisualEffect.optional(this.config, "visuals.cone_visual");
        this.ringVisual = VisualEffect.optional(this.config, "visuals.ring_visual");
        this.hitVisual = VisualEffect.optional(this.config, "visuals.hit_visual");
        this.hitStatus = this.config.contains("status") ? StatusEffects.Spec.fromConfig(this.config) : null;
    }

    @Override
    protected void onCast(Hero hero) {
        if (fireFromPress) pressOrigin = hero.getController().getEyeLocation();
    }

    @Override
    public void perform(Hero hero) {
        Location start = fireFromPress ? pressOrigin : hero.getController().getEyeLocation();
        lingerDirection = start.getDirection();
        castOrigin = start.clone();
        castDirection = lingerDirection.clone();
        double effectiveRange = PracticeManager.clampPracticeRange(hero, start, lingerDirection, range);
        if (effectiveRange <= 0) return;

        activationSound.play(hero.getController().getLocation(), hero.getController());
        double endRadius = minRadius + (effectiveRange / range) * (radius - minRadius);
        // The onHit lambda reads the FIELD so lingering ticks knock back along the current aim.
        Hitbox hitbox = Hitbox.cone(start, lingerDirection, minRadius, endRadius, effectiveRange)
                .exclude(hero.getController().getEntity())
                .filter(victim -> PracticeManager.isWithinPracticeBounds(hero, victim.getLocation()))
                .checkWalls(!piercesWalls)
                .onHit((victim) -> onHit(hero, victim, lingerDirection));
        if (hitIntervalMs > 0) {
            hitbox.trackHits(rehitDelayMs());
        } else {
            hitbox.trackHits();
        }
        hitbox.excludeTeammates(hero.getController().getEntity());
        hitbox.check();
        displayVisuals(hero, start, lingerDirection);

        int totalTicks = (int) (activeDuration / Heroes.MS_PER_TICK);
        if (totalTicks > 1) {
            lingerHitbox = hitbox;
            lingerTicksLeft = totalTicks - 1; // this tick already checked
            repeatTickCounter = 0;
            loopSoundTickCounter = 0;
            replayTicksLeft = repeatIntervalTicks > 0
                    ? 0
                    : (replayDelayTicks < 0 ? totalTicks - (totalTicks / 2) : replayDelayTicks);
            onLingerStart(hero);
        }
    }

    /** How long a victim is safe after a hit, when {@code hit_interval_ticks} is above 0. */
    protected long rehitDelayMs() {
        return hitIntervalMs;
    }

    @Override
    protected final void onTick(Hero hero) {
        if (lingerHitbox != null || replayTicksLeft > 0) {
            if (hero.getController() == null || hero.getController().getEntity() == null) {
                endLinger(hero);
            } else {
                Location eye = hero.getController().getEyeLocation();
                if (lingerHitbox != null) {
                    if (fireFromPress) {
                        lingerHitbox.check();
                    } else {
                        lingerDirection = resolveLingerDirection(hero, lingerDirection, eye.getDirection());
                        lingerHitbox.moveTo(eye).reorient(lingerDirection).check();
                    }
                    if (lingerHitbox != null) {
                        if (repeatIntervalTicks > 0 && ++repeatTickCounter >= repeatIntervalTicks) {
                            repeatTickCounter = 0;
                            displayVisuals(hero, fireFromPress ? castOrigin.clone() : eye, lingerDirection);
                        }
                        if (loopSoundInterval > 0 && ++loopSoundTickCounter >= loopSoundInterval) {
                            loopSoundTickCounter = 0;
                            loopSound.play(hero.getController().getLocation(), hero.getController());
                        }
                        if (--lingerTicksLeft <= 0) {
                            finishLingerNaturally(hero);
                        }
                    }
                }
                // The replay may outlive the linger hitbox (see field comment). It is visual only and
                // follows the current aim unless replay_at_cast pins it to the cast.
                if (replayTicksLeft > 0 && --replayTicksLeft == 0) {
                    if (replayAtCast) {
                        displayVisuals(hero, castOrigin.clone(), castDirection.clone());
                    } else {
                        displayVisuals(hero, eye, eye.getDirection());
                    }
                }
            }
        }
        onConeTick(hero);
    }

    protected final boolean isLingering() {
        return lingerHitbox != null;
    }

    /**
     * Resolves the cone's direction on each lingering tick. Defaults to snapping immediately to
     * {@code aimDirection}; kits can override to apply turn smoothing.
     */
    protected Vector resolveLingerDirection(Hero hero, Vector currentDirection, Vector aimDirection) {
        return aimDirection;
    }

    /** Ends an active linger window early (cancelling any pending replay) and invokes {@link #onLingerEnd(Hero)} once. */
    protected final void endLinger(Hero hero) {
        boolean wasLingering = lingerHitbox != null;
        clearLinger();
        if (wasLingering) {
            onLingerEnd(hero);
        }
    }

    private void finishLingerNaturally(Hero hero) {
        // Keep replayTicksLeft intact so legacy short-linger cones can still fire a post-linger visual replay.
        lingerHitbox = null;
        lingerTicksLeft = 0;
        repeatTickCounter = 0;
        loopSoundTickCounter = 0;
        onLingerEnd(hero);
    }

    protected void onLingerStart(Hero hero) {}
    protected void onLingerEnd(Hero hero) {}
    protected void onConeTick(Hero hero) {}

    private void clearLinger() {
        lingerHitbox = null;
        lingerTicksLeft = 0;
        replayTicksLeft = 0;
        repeatTickCounter = 0;
        loopSoundTickCounter = 0;
    }

    @Override
    public void onDeath(Hero hero) {
        super.onDeath(hero);
        endLinger(hero);
    }

    @Override
    public void onOwnerLost(Hero hero) {
        super.onOwnerLost(hero);
        endLinger(hero);
        if (hitStatus != null) StatusEffects.removeAllFrom(this);
    }

    protected double visualRange(Hero hero, Location start, Vector direction) {
        return PracticeManager.clampPracticeRange(hero, start, direction, range);
    }

    protected void displayVisuals(Hero hero, Location start, Vector direction) {
        double effectiveRange = visualRange(hero, start, direction);
        if (effectiveRange <= 0) return;

        PracticeArena arena = PracticeManager.practiceArenaOf(hero);
        // Cone Visual loop — same frustum taper as the hitbox, so what you see is what hits.
        for (double d = spacing; d <= effectiveRange; d += spacing) {
            double r = minRadius + (d / range) * (radius - minRadius);
            Location loc = start.clone().add(direction.clone().multiply(d));
            if (arena == null || arena.contains(loc)) {
                coneVisual.play(loc, direction, r, hero.getSkin().getId());
            }
        }

        // Ring at end
        Location endLoc = start.clone().add(direction.clone().multiply(effectiveRange));
        if (arena == null || arena.contains(endLoc)) {
            double endRadius = minRadius + (effectiveRange / range) * (radius - minRadius);
            ringVisual.play(endLoc, direction, endRadius, hero.getSkin().getId());
        }
    }

    /** Applies the optional {@code status:} block on an accepted cone hit. Override to supply a callback or opt out. */
    protected void applyHitStatus(Hero attacker, LivingEntity victim) {
        if (hitStatus != null) {
            StatusEffects.applyTo(victim, hitStatus, this, attacker, null);
        }
    }

    protected void applyInteraction(Hero hero, LivingEntity victim, Vector direction) {
        Interactions.InteractionBuilder interaction = hit(hero, victim);
        double dmg = calcDamage(hero, victim);
        double kb = calcKnockback(hero, victim);
        if (interaction.damage(dmg).knockback(kb).direction(direction).execute()) {
            applyHitStatus(hero, victim);
        }
    }

    protected void onHit(Hero hero, LivingEntity victim, Vector direction) {
        hitSound.play(victim.getEyeLocation(), hero.getController());
        hitVisual.play(victim.getEyeLocation());
        applyInteraction(hero, victim, direction);
    }
}