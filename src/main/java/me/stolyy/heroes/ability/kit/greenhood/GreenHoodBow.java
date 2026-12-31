package me.stolyy.heroes.ability.kit.greenhood;

import me.stolyy.heroes.ability.Ability;
import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.mechanics.StatusEffects;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.physics.VectorUtil;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import me.stolyy.heroes.vfx.effect.VisualEffect;
import me.stolyy.heroes.vfx.ui.visual.ProgressBar;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.Arrow;
import org.bukkit.entity.LivingEntity;
import org.bukkit.event.entity.EntityShootBowEvent;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public class GreenHoodBow extends BaseAbility {
    private static final class TrackedArrow {
        final AbstractArrow arrow;
        final ArrowShot shot;
        final boolean showTrail;
        Location prevLoc;

        TrackedArrow(AbstractArrow arrow, ArrowShot shot, boolean showTrail) {
            this.arrow = arrow;
            this.shot = shot;
            this.showTrail = showTrail;
            this.prevLoc = arrow.getLocation();
        }
    }

    private static final class PendingBarrage {
        final Hero hero;
        final double speed;
        final boolean critical;
        final Map<UUID, Integer> volleyHits;
        int remaining;
        int delayTicks;

        PendingBarrage(Hero hero, double speed, boolean critical,
                       Map<UUID, Integer> volleyHits, int remaining, int delayTicks) {
            this.hero = hero;
            this.speed = speed;
            this.critical = critical;
            this.volleyHits = volleyHits;
            this.remaining = remaining;
            this.delayTicks = delayTicks;
        }
    }

    private final double speedMax;
    private final double speedMin;
    private final double hitRadius;
    private final int maxOverchargeTicks;
    private final double forceMultiplier;
    private final int minArrows;
    private final int maxDrawArrows;
    private final int overchargeBonusArrows;
    private final int burstDelayTicks;
    private final double spreadDeg;
    private final double damageDecay;
    private final double kbDecay;
    private final boolean followupAdditiveKb;

    private final SoundEffect fireSound;
    private final SoundEffect hitSound;
    private final SoundEffect drawReadySound;
    private final SoundEffect arrowGainSound;
    private final double arrowGainPitchAdd;
    private final SoundEffect fullDrawSound;
    private final SoundEffect maxOverchargeSound;
    private final VisualEffect trailVisual;
    private final Map<UUID, TrackedArrow> activeArrows = new HashMap<>();
    private final List<PendingBarrage> pendingBarrages = new ArrayList<>();
    /** How far into the current draw the charging sounds have been played. */
    private long soundedMs;

    public GreenHoodBow(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        Configs.requireDouble(this.config, "damage");
        Configs.requireDouble(this.config, "knockback");
        this.speedMax = Configs.requireDouble(this.config, "speed_max");
        this.speedMin = Configs.requireDouble(this.config, "speed_min");
        this.hitRadius = Configs.requireDouble(this.config, "hit_radius");
        this.maxOverchargeTicks = Configs.requireInt(this.config, "max_overcharge_ticks");
        this.forceMultiplier = Configs.requireDouble(this.config, "force_multiplier");
        this.minArrows = Configs.requireInt(this.config, "min_arrows");
        this.maxDrawArrows = Configs.requireInt(this.config, "max_draw_arrows");
        this.overchargeBonusArrows = Configs.requireInt(this.config, "overcharge_bonus_arrows");
        this.burstDelayTicks = Configs.requireInt(this.config, "burst_delay_ticks");
        this.spreadDeg = Configs.requireDouble(this.config, "spread_deg");
        this.damageDecay = Configs.requireDouble(this.config, "damage_decay");
        this.kbDecay = Configs.requireDouble(this.config, "kb_decay");
        this.followupAdditiveKb = Configs.requireBoolean(this.config, "followup_additive_kb");

        this.fireSound = SoundEffect.optional(this.config, "visuals.fire_sound");
        this.hitSound = new SoundEffect(Configs.requireSection(this.config, "visuals.hit_sound"));
        this.drawReadySound = new SoundEffect(Configs.requireSection(this.config, "visuals.draw_ready_sound"));
        this.arrowGainSound = new SoundEffect(Configs.requireSection(this.config, "visuals.arrow_gain_sound"));
        this.arrowGainPitchAdd = Configs.requireDouble(this.config, "visuals.arrow_gain_pitch_add");
        this.fullDrawSound = new SoundEffect(Configs.requireSection(this.config, "visuals.full_draw_sound"));
        this.maxOverchargeSound = new SoundEffect(Configs.requireSection(this.config, "visuals.max_overcharge_sound"));
        this.trailVisual = VisualEffect.optional(this.config, "visuals.trail_visual");
    }

    /** Draw force times {@code speed_max}, never below {@code speed_min}, scaled by the arrow type's own multiplier. */
    public double launchSpeed(double force, double forceMultiplier) {
        return Math.max(speedMin, force * speedMax) * forceMultiplier;
    }

    /** Sends the arrow along {@code aim} at {@code speed}; the shooter's own movement adds nothing. */
    public void launch(AbstractArrow arrow, Vector aim, double speed, ArrowShot shot) {
        launch(arrow, aim, speed, shot, false);
    }

    private void launch(AbstractArrow arrow, Vector aim, double speed, ArrowShot shot, boolean showTrail) {
        arrow.setVelocity(aim.clone().normalize().multiply(speed));
        arrow.setPickupStatus(AbstractArrow.PickupStatus.DISALLOWED);
        activeArrows.put(arrow.getUniqueId(), new TrackedArrow(arrow, shot, showTrail));
    }

    public boolean ownsArrow(UUID arrowId) {
        return activeArrows.containsKey(arrowId);
    }

    @Override
    public void perform(Hero hero) {
    }

    public void handleShoot(Hero hero, EntityShootBowEvent event, Vector aim,
                            double charge, int overchargeTicks, double force) {
        AbstractArrow arrow = (AbstractArrow) event.getProjectile();
        ArmedShot chosen = armedShot(hero);
        if (chosen != null) {
            if (!chosen.fireFromBow(hero, this, arrow, aim, charge, overchargeTicks, force)) {
                event.setCancelled(true);
            }
            return;
        }

        double speed = launchSpeed(force, forceMultiplier);
        boolean critical = arrow.isCritical() || charge >= 0.99 || overchargeTicks > 0;
        arrow.setCritical(critical);

        // Shared across every arrow in this volley so decay counts hits landed per victim, not arrow index.
        Map<UUID, Integer> volleyHits = new HashMap<>();
        launchVolleyArrow(arrow, aim, speed, volleyHits);

        int totalArrows = arrowCount(charge, overchargeTicks);
        if (totalArrows > 1) {
            pendingBarrages.add(new PendingBarrage(
                    hero, speed, critical, volleyHits, totalArrows - 1, Math.max(1, burstDelayTicks)));
        }
    }

    /** The armed shot the next arrow becomes, or null when it is a plain Barrage. */
    private ArmedShot armedShot(Hero hero) {
        ArmedShot chosen = null;
        for (Ability ability : hero.getAbilities()) {
            if (ability instanceof ArmedShot armed && armed.isArmed()) {
                if (armed.hasPriority()) return armed;
                if (chosen == null) chosen = armed;
            }
        }
        return chosen;
    }

    private int arrowCount(double charge, int overchargeTicks) {
        int drawArrows = minArrows + (int) Math.floor(Math.clamp(charge, 0.0, 1.0) * Math.max(0, maxDrawArrows - minArrows) + 1e-9);
        double overchargeFrac = maxOverchargeTicks > 0
                ? Math.min(1.0, overchargeTicks / (double) maxOverchargeTicks) : 0.0;
        int bonusArrows = overchargeBonusArrows > 0
                ? (int) Math.floor(overchargeFrac * overchargeBonusArrows + 1e-9) : 0;
        return Math.max(1, drawArrows + bonusArrows);
    }

    /** The arrow's critical flag is already set: only a fully drawn shot is critical, and only those show the trail. */
    private void launchVolleyArrow(AbstractArrow arrow, Vector dir, double speed,
                                   Map<UUID, Integer> volleyHits) {
        launch(arrow, dir, speed, new ArrowShot() {
            @Override
            public void onEntityHit(Hero h, LivingEntity victim, AbstractArrow a) {
                int hitIndex = volleyHits.merge(victim.getUniqueId(), 1, Integer::sum) - 1;
                double dmg = damage * Math.pow(damageDecay, hitIndex);
                double kb = knockback * Math.pow(kbDecay, hitIndex);
                boolean additive = hitIndex > 0 && followupAdditiveKb;

                hitSound.play(victim.getEyeLocation(), h.getController());
                hit(h, victim)
                        .damage(dmg)
                        .knockback(kb)
                        .direction(a.getVelocity())
                        .accumulate(additive)
                        .execute();
                a.remove();
            }

            @Override
            public void onGroundHit(Hero h, AbstractArrow a) {
                a.remove();
            }
        }, arrow.isCritical());
    }

    public void handleEntityHit(Hero hero, AbstractArrow arrow, LivingEntity victim) {
        TrackedArrow tracked = activeArrows.remove(arrow.getUniqueId());
        if (tracked != null) {
            if (!PracticeManager.isWithinPracticeBounds(hero, arrow.getLocation())
                    || !PracticeManager.isWithinPracticeBounds(hero, victim.getLocation())) {
                arrow.remove();
                return;
            }
            tracked.shot.onEntityHit(hero, victim, arrow);
        }
    }

    public void handleGroundHit(Hero hero, AbstractArrow arrow) {
        TrackedArrow tracked = activeArrows.remove(arrow.getUniqueId());
        if (tracked != null) {
            if (!PracticeManager.isWithinPracticeBounds(hero, arrow.getLocation())) {
                arrow.remove();
                return;
            }
            tracked.shot.onGroundHit(hero, arrow);
        }
    }

    @Override
    public boolean isIndependent() {
        return true;
    }

    @Override
    protected void onTick(Hero hero) {
        tickPendingBarrages(hero);
        LivingEntity shooter = hero.getController() != null ? hero.getController().getEntity() : null;
        for (TrackedArrow tracked : new ArrayList<>(activeArrows.values())) {
            AbstractArrow arrow = tracked.arrow;
            if (!arrow.isValid() || shooter == null) {
                activeArrows.remove(arrow.getUniqueId());
                continue;
            }
            Location current = arrow.getLocation();
            if (!PracticeManager.isWithinPracticeBounds(hero, current)) {
                activeArrows.remove(arrow.getUniqueId());
                arrow.remove();
                continue;
            }
            Vector delta = current.toVector().subtract(tracked.prevLoc.toVector());
            if (delta.lengthSquared() < 0.0001) {
                tracked.prevLoc = current;
                continue;
            }
            if (tracked.showTrail) {
                trailVisual.play(current, delta);
            }
            // Vanilla arrow has already resolved blocks; sweep only entities along its actual step.
            Set<LivingEntity> victims = Hitbox.box(tracked.prevLoc, delta, hitRadius, hitRadius, delta.length())
                    .exclude(shooter)
                    .excludeTeammates(shooter)
                    .filter(victim -> PracticeManager.isWithinPracticeBounds(hero, victim.getLocation()))
                    .pierce(false)
                    .get();
            tracked.prevLoc = current;

            if (!victims.isEmpty()) {
                activeArrows.remove(arrow.getUniqueId());
                tracked.shot.onEntityHit(hero, victims.iterator().next(), arrow);
            }
        }

        tickDraw(hero);
    }

    private void tickDraw(Hero hero) {
        if (hero.isEliminated() || hero.isRespawning() || !hero.getController().isDrawingBow()) {
            soundedMs = 0;
            return;
        }
        long heldMs = GreenHoodListener.drawHeldMs(hero.getController().getUniqueId());
        ArmedShot armed = armedShot(hero);
        int overchargeCapTicks = armed == null ? maxOverchargeTicks : armed.maxOverchargeTicks();
        if (overchargeCapTicks > 0 && heldMs > GreenHoodListener.FULL_DRAW_MS) {
            double fraction = Math.min(1.0, (heldMs - GreenHoodListener.FULL_DRAW_MS) / (overchargeCapTicks * 50.0));
            hero.getController().showActionBarPrompt(ProgressBar.actionBar("Overcharge", NamedTextColor.GOLD, fraction));
        }

        // A shorter hold than last tick means he released and drew again in between.
        if (heldMs < soundedMs) soundedMs = 0;
        // Silent while stunned or grabbed; if he is still drawing afterwards, only the latest step sounds.
        if (hero.status().blocks(StatusEffects.Restriction.ABILITIES)) return;
        playDrawSounds(hero, armed, overchargeCapTicks, soundedMs, heldMs);
        soundedMs = heldMs;
    }

    /**
     * Plays what the draw reached between {@code fromMs} and {@code toMs}: the bow being ready to fire, a gained arrow,
     * full draw or full overcharge. An armed shot is a single one, but gets the same sounds up to full draw.
     */
    private void playDrawSounds(Hero hero, ArmedShot armed, int overchargeCapTicks, long fromMs, long toMs) {
        Location eye = hero.getController().getEyeLocation();
        int arrows = arrowsGained(armed, toMs);
        if (arrows > arrowsGained(armed, fromMs)) {
            arrowGainSound.withPitchAdded((arrows - minArrows - 1) * arrowGainPitchAdd)
                    .play(eye, hero.getController());
        } else if (fromMs < GreenHoodListener.MIN_DRAW_MS && toMs >= GreenHoodListener.MIN_DRAW_MS) {
            drawReadySound.play(eye, hero.getController());
        }
        long maxOverchargeMs = GreenHoodListener.FULL_DRAW_MS + overchargeCapTicks * 50L;
        if (overchargeCapTicks > 0 && fromMs < maxOverchargeMs && toMs >= maxOverchargeMs) {
            maxOverchargeSound.play(eye, hero.getController());
        } else if (fromMs < GreenHoodListener.FULL_DRAW_MS && toMs >= GreenHoodListener.FULL_DRAW_MS) {
            fullDrawSound.play(eye, hero.getController());
        }
    }

    /** The arrows a draw of {@code heldMs} is worth, leaving out those from overcharging when something else is armed. */
    private int arrowsGained(ArmedShot armed, long heldMs) {
        return arrowCount(GreenHoodListener.charge(heldMs), armed == null ? GreenHoodListener.overchargeTicks(heldMs) : 0);
    }

    private void tickPendingBarrages(Hero hero) {
        if (pendingBarrages.isEmpty()) return;
        if (hero.isRespawning() || hero.isEliminated() || hero.getController() == null
                || hero.getController().getEntity() == null
                || hero.status().blocks(StatusEffects.Restriction.ABILITIES)) {
            pendingBarrages.clear();
            return;
        }
        LivingEntity shooter = hero.getController().getEntity();
        for (PendingBarrage b : new ArrayList<>(pendingBarrages)) {
            if (--b.delayTicks > 0) continue;
            Location eye = hero.getController().getEyeLocation();
            Vector aim = eye.getDirection().normalize();
            Vector dir = spreadDeg > 0 ? VectorUtil.randomSpread(aim, spreadDeg) : aim;
            // spawnArrow orients the entity's yaw/pitch from dir instead of Bukkit's inverted location yaw.
            Arrow extra = shooter.getWorld().spawnArrow(eye, dir, (float) b.speed, 0f);
            extra.setShooter(shooter);
            extra.setCritical(b.critical);
            fireSound.play(eye, hero.getController());

            launchVolleyArrow(extra, dir, b.speed, b.volleyHits);

            if (--b.remaining <= 0) {
                pendingBarrages.remove(b);
            } else {
                b.delayTicks = Math.max(1, burstDelayTicks);
            }
        }
    }

    @Override
    public void onDeath(Hero hero) {
        super.onDeath(hero);
        pendingBarrages.clear();
    }

    @Override
    public void onOwnerLost(Hero hero) {
        pendingBarrages.clear();
        for (TrackedArrow tracked : activeArrows.values()) {
            if (tracked.arrow.isValid()) tracked.arrow.remove();
        }
        activeArrows.clear();
        super.onOwnerLost(hero);
    }
}
