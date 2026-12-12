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
        final double damage;
        final double speed;
        final boolean critical;
        int arrowIndex;
        int remaining;
        int delayTicks;

        PendingBarrage(Hero hero, double damage, double speed, boolean critical, int remaining, int delayTicks) {
            this.hero = hero;
            this.damage = damage;
            this.speed = speed;
            this.critical = critical;
            this.arrowIndex = 1;
            this.remaining = remaining;
            this.delayTicks = delayTicks;
        }
    }

    private final double speedMax;
    private final double speedMin;
    private final double hitRadius;

    private final double minDamage, maxDamage;
    private final double normalForceMultiplier;
    private final double overchargeDamageMultiplier;
    private final int maxOverchargeTicks;
    private final int minArrows;
    private final int maxDrawArrows;
    private final int overchargeBonusArrows;
    private final int burstDelayTicks;
    private final double spreadDeg;
    private final double followupKbDecay;
    private final boolean followupAdditiveKb;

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

        ConfigurationSection normal = Configs.requireSection(this.config, "normal");
        this.minDamage = Configs.requireDouble(normal, "min_damage");
        this.maxDamage = Configs.requireDouble(normal, "max_damage");
        this.normalForceMultiplier = Configs.requireDouble(normal, "force_multiplier");
        this.overchargeDamageMultiplier = Configs.requireDouble(normal, "overcharge_damage_multiplier");
        this.maxOverchargeTicks = Configs.requireInt(normal, "max_overcharge_ticks");
        this.minArrows = Configs.requireInt(normal, "min_arrows");
        this.maxDrawArrows = Configs.requireInt(normal, "max_draw_arrows");
        this.overchargeBonusArrows = Configs.requireInt(normal, "overcharge_bonus_arrows");
        this.burstDelayTicks = Configs.requireInt(normal, "burst_delay_ticks");
        this.spreadDeg = Configs.requireDouble(normal, "spread_deg");
        this.followupKbDecay = Configs.requireDouble(normal, "followup_kb_decay");
        this.followupAdditiveKb = Configs.requireBoolean(normal, "followup_additive_kb");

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

        double dmg = overchargeDamage(minDamage, maxDamage, charge, overchargeTicks, maxOverchargeTicks, overchargeDamageMultiplier);
        double speed = launchSpeed(force, normalForceMultiplier);
        int drawArrows = minArrows + (int) Math.floor(Math.clamp(charge, 0.0, 1.0) * Math.max(0, maxDrawArrows - minArrows) + 1e-9);
        double overchargeFrac = maxOverchargeTicks > 0
                ? Math.min(1.0, overchargeTicks / (double) maxOverchargeTicks) : 0.0;
        int bonusArrows = overchargeBonusArrows > 0
                ? (int) Math.floor(overchargeFrac * overchargeBonusArrows + 1e-9) : 0;
        int arrowCount = Math.max(1, drawArrows + bonusArrows);
        boolean critical = arrow.isCritical() || charge >= 0.99 || overchargeTicks > 0;
        arrow.setCritical(critical);

        Vector firstDir = spreadDeg > 0 ? VectorUtil.randomSpread(aim, spreadDeg) : aim;
        launchBarrageArrow(arrow, firstDir, speed, dmg, 0);
        if (arrowCount > 1) {
            pendingBarrages.add(new PendingBarrage(hero, dmg, speed, critical, arrowCount - 1, Math.max(1, burstDelayTicks)));
        }
    }

    private void launchBarrageArrow(AbstractArrow arrow, Vector dir, double speed, double dmg, int arrowIndex) {
        boolean additive = followupAdditiveKb && arrowIndex > 0;
        double arrowKb = arrowIndex == 0 ? knockback : knockback * Math.pow(followupKbDecay, arrowIndex);
        launch(arrow, dir, speed, new ArrowShot() {
            @Override
            public void onEntityHit(Hero h, LivingEntity victim, AbstractArrow a) {
                hitSound.play(victim.getEyeLocation(), h.getController());
                hit(h, victim)
                        .damage(dmg)
                        .knockback(arrowKb)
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
            Vector dir = spreadDeg > 0 ? VectorUtil.randomSpread(aim, spreadDeg) : aim;
            // spawnArrow orients the entity's yaw/pitch from dir instead of Bukkit's inverted location yaw.
            Arrow extra = shooter.getWorld().spawnArrow(eye, dir, (float) b.speed, 0f);
            extra.setShooter(shooter);
            extra.setCritical(b.critical);
            fireSound.play(eye, hero.getController());
            launchBarrageArrow(extra, dir, b.speed, b.damage, b.arrowIndex++);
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
    }
}
