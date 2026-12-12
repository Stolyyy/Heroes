package me.stolyy.heroes.ability.kit.greenhood;

import me.stolyy.heroes.ability.Ability;
import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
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
        final double baseDamage;
        final double speed;
        final boolean critical;
        int barrageIndex; // 0 = first barrage arrow (arrow #2 overall), 1 = second barrage arrow, etc.
        int remaining;
        int delayTicks;

        PendingBarrage(Hero hero, double baseDamage, double speed, boolean critical, int remaining, int delayTicks) {
            this.hero = hero;
            this.baseDamage = baseDamage;
            this.speed = speed;
            this.critical = critical;
            this.barrageIndex = 0;
            this.remaining = remaining;
            this.delayTicks = delayTicks;
        }
    }

    private final double speedMax;
    private final double speedMin;
    private final double hitRadius;
    private final int maxOverchargeTicks;

    // First arrow stats
    private final double firstMinDamage, firstMaxDamage;
    private final double firstKnockback;
    private final boolean firstAdditiveKb;
    private final double firstForceMultiplier;
    private final double firstOverchargeDamageMultiplier;
    private final double firstSpreadDeg;

    // Barrage arrow stats (first barrage arrow + decay for subsequent barrage arrows)
    private final double barrageMinDamage, barrageMaxDamage;
    private final double barrageKnockback;
    private final boolean barrageAdditiveKb;
    private final double barrageKbDecay;
    private final double barrageDamageDecay;
    private final double barrageForceMultiplier;
    private final double barrageOverchargeDamageMultiplier;
    private final int minArrows;
    private final int maxDrawArrows;
    private final int overchargeBonusArrows;
    private final int burstDelayTicks;
    private final double barrageSpreadDeg;

    private final SoundEffect fireSound;
    private final SoundEffect hitSound;
    private final VisualEffect trailVisual;
    private final Map<UUID, TrackedArrow> activeArrows = new HashMap<>();
    private final List<PendingBarrage> pendingBarrages = new ArrayList<>();

    public GreenHoodBow(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.speedMax = Configs.requireDouble(this.config, "speed_max");
        this.speedMin = Configs.requireDouble(this.config, "speed_min");
        this.hitRadius = Configs.requireDouble(this.config, "hit_radius");
        this.maxOverchargeTicks = Configs.requireInt(this.config, "max_overcharge_ticks");

        ConfigurationSection first = Configs.requireSection(this.config, "first_arrow");
        this.firstMinDamage = Configs.requireDouble(first, "min_damage");
        this.firstMaxDamage = Configs.requireDouble(first, "max_damage");
        this.firstKnockback = Configs.requireDouble(first, "knockback");
        this.firstAdditiveKb = Configs.requireBoolean(first, "additive_kb");
        this.firstForceMultiplier = Configs.requireDouble(first, "force_multiplier");
        this.firstOverchargeDamageMultiplier = Configs.requireDouble(first, "overcharge_damage_multiplier");
        this.firstSpreadDeg = Configs.requireDouble(first, "spread_deg");

        ConfigurationSection barrage = Configs.requireSection(this.config, "barrage");
        this.barrageMinDamage = Configs.requireDouble(barrage, "min_damage");
        this.barrageMaxDamage = Configs.requireDouble(barrage, "max_damage");
        this.barrageKnockback = Configs.requireDouble(barrage, "knockback");
        this.barrageAdditiveKb = Configs.requireBoolean(barrage, "additive_kb");
        this.barrageKbDecay = Configs.requireDouble(barrage, "kb_decay");
        this.barrageDamageDecay = Configs.requireDouble(barrage, "damage_decay");
        this.barrageForceMultiplier = Configs.requireDouble(barrage, "force_multiplier");
        this.barrageOverchargeDamageMultiplier = Configs.requireDouble(barrage, "overcharge_damage_multiplier");
        this.minArrows = Configs.requireInt(barrage, "min_arrows");
        this.maxDrawArrows = Configs.requireInt(barrage, "max_draw_arrows");
        this.overchargeBonusArrows = Configs.requireInt(barrage, "overcharge_bonus_arrows");
        this.burstDelayTicks = Configs.requireInt(barrage, "burst_delay_ticks");
        this.barrageSpreadDeg = Configs.requireDouble(barrage, "spread_deg");

        this.fireSound = SoundEffect.optional(this.config, "visuals.fire_sound");
        this.hitSound = new SoundEffect(Configs.requireSection(this.config, "visuals.hit_sound"));
        this.trailVisual = VisualEffect.optional(this.config, "visuals.trail_visual");
    }

    public static double overchargeDamage(double minDamage, double maxDamage, double charge,
                                          int overchargeTicks, int maxOverchargeTicks, double overchargeMult) {
        double overchargeFraction = maxOverchargeTicks > 0
                ? Math.min(1.0, overchargeTicks / (double) maxOverchargeTicks) : 0;
        double factor = 1.0 + overchargeFraction * (overchargeMult - 1.0);
        return (minDamage + (maxDamage - minDamage) * charge) * factor;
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
        ArmedShot chosen = null;
        for (Ability ability : hero.getAbilities()) {
            if (ability instanceof ArmedShot armed && armed.isArmed()) {
                if (armed.hasPriority()) {
                    chosen = armed;
                    break;
                }
                if (chosen == null) chosen = armed;
            }
        }
        if (chosen != null) {
            if (!chosen.fireFromBow(hero, this, arrow, aim, charge, overchargeTicks, force)) {
                event.setCancelled(true);
            }
            return;
        }

        double firstDmg = overchargeDamage(
                firstMinDamage, firstMaxDamage, charge, overchargeTicks, maxOverchargeTicks, firstOverchargeDamageMultiplier);
        double firstSpeed = launchSpeed(force, firstForceMultiplier);
        boolean critical = arrow.isCritical() || charge >= 0.99 || overchargeTicks > 0;
        arrow.setCritical(critical);

        Vector firstDir = firstSpreadDeg > 0 ? VectorUtil.randomSpread(aim, firstSpreadDeg) : aim;
        launchTrackedArrow(arrow, firstDir, firstSpeed, firstDmg, firstKnockback, firstAdditiveKb);

        int drawArrows = minArrows + (int) Math.floor(Math.clamp(charge, 0.0, 1.0) * Math.max(0, maxDrawArrows - minArrows) + 1e-9);
        double overchargeFrac = maxOverchargeTicks > 0
                ? Math.min(1.0, overchargeTicks / (double) maxOverchargeTicks) : 0.0;
        int bonusArrows = overchargeBonusArrows > 0
                ? (int) Math.floor(overchargeFrac * overchargeBonusArrows + 1e-9) : 0;
        int totalArrows = Math.max(1, drawArrows + bonusArrows);
        if (totalArrows > 1) {
            double barrageDmg = overchargeDamage(
                    barrageMinDamage, barrageMaxDamage, charge, overchargeTicks, maxOverchargeTicks, barrageOverchargeDamageMultiplier);
            double barrageSpeed = launchSpeed(force, barrageForceMultiplier);
            pendingBarrages.add(new PendingBarrage(
                    hero, barrageDmg, barrageSpeed, critical, totalArrows - 1, Math.max(1, burstDelayTicks)));
        }
    }

    private void launchTrackedArrow(AbstractArrow arrow, Vector dir, double speed, double dmg, double kb, boolean additive) {
        launch(arrow, dir, speed, new ArrowShot() {
            @Override
            public void onEntityHit(Hero h, LivingEntity victim, AbstractArrow a) {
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
        }, true);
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

        if (!hero.isEliminated() && hero.getController().isDrawingBow()) {
            long heldMs = GreenHoodListener.drawHeldMs(hero.getController().getUniqueId());
            if (heldMs > GreenHoodListener.FULL_DRAW_MS) {
                double fraction = maxOverchargeTicks > 0
                        ? Math.min(1.0, (heldMs - GreenHoodListener.FULL_DRAW_MS) / (maxOverchargeTicks * 50.0)) : 0;
                hero.getController().sendActionBar(ProgressBar.actionBar("Overcharge", NamedTextColor.GOLD, fraction));
            }
        }
    }

    private void tickPendingBarrages(Hero hero) {
        if (pendingBarrages.isEmpty()) return;
        if (hero.isRespawning() || hero.isEliminated() || hero.getController() == null
                || hero.getController().getEntity() == null) {
            pendingBarrages.clear();
            return;
        }
        LivingEntity shooter = hero.getController().getEntity();
        for (PendingBarrage b : new ArrayList<>(pendingBarrages)) {
            if (--b.delayTicks > 0) continue;
            Location eye = hero.getController().getEyeLocation();
            Vector aim = eye.getDirection().normalize();
            Vector dir = barrageSpreadDeg > 0 ? VectorUtil.randomSpread(aim, barrageSpreadDeg) : aim;
            // spawnArrow orients the entity's yaw/pitch from dir instead of Bukkit's inverted location yaw.
            Arrow extra = shooter.getWorld().spawnArrow(eye, dir, (float) b.speed, 0f);
            extra.setShooter(shooter);
            extra.setCritical(b.critical);
            fireSound.play(eye, hero.getController());

            int idx = b.barrageIndex++;
            double dmg = b.baseDamage * Math.pow(barrageDamageDecay, idx);
            double kb = barrageKnockback * Math.pow(barrageKbDecay, idx);
            launchTrackedArrow(extra, dir, b.speed, dmg, kb, barrageAdditiveKb);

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
