package me.stolyy.heroes.ability.kit.sato;

import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.mechanics.StatusEffects;
import me.stolyy.heroes.physics.WallDetection;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import me.stolyy.heroes.vfx.effect.VisualEffect;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

/**
 * Sato's movement ({@code type: satoblink}, {@code activation: SNEAK}): holding sneak drains energy,
 * and releasing it teleports him along his look by {@code blocks_per_energy} for every point drained,
 * stopping short of walls. Nothing happens, and the energy comes back, unless at least
 * {@code min_energy} was drained; {@code visuals.ready_sound} plays to him when that much has been.
 * The cooldown starts at the release, so the ability needs {@code cooldown_starts: RESOLVE}.
 * While he holds, double-jumping is disabled and downward fall velocity smoothly slows over
 * {@code fall_slow_ticks} into a near-stall at {@code stall_fall_speed} (without altering the
 * gravity attribute, so knockback taken stays unaffected). With {@code once_per_airtime} a blink
 * cannot be started again until he has stood on something.
 */
public class SatoBlink extends BaseAbility {
    private static final double SWEEP_STEP = 0.25;
    private static final Particle.DustOptions LANDING_CHARGING =
            new Particle.DustOptions(Color.fromRGB(145, 145, 165), 0.9f);
    private static final Particle.DustOptions LANDING_READY =
            new Particle.DustOptions(Color.fromRGB(180, 110, 255), 1.15f);

    private final double drainPerTick;
    private final double minEnergy;
    private final double blocksPerEnergy;
    private final boolean keepMomentum;
    private final int fallSlowTicks;
    private final double stallFallSpeed;
    private final boolean oncePerAirtime;

    private final SoundEffect chargeSound;
    private final SoundEffect readySound;
    private final SoundEffect blinkSound;
    private final VisualEffect chargeVisual;
    private final VisualEffect departVisual;
    private final VisualEffect trailVisual;
    private final VisualEffect arriveVisual;

    private boolean charging;
    private double drained;
    private boolean readyAnnounced;
    private int chargeTicks;
    private double maxInitialFall;
    // Set by a blink and cleared the next time he stands on something (once_per_airtime).
    private boolean spentInAir;

    public SatoBlink(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        if (!deferCooldown) {
            throw new IllegalStateException("SatoBlink needs cooldown_starts: RESOLVE (its cooldown starts at the release)");
        }
        this.drainPerTick = Configs.requireDouble(this.config, "drain_per_tick");
        this.minEnergy = Configs.requireDouble(this.config, "min_energy");
        this.blocksPerEnergy = Configs.requireDouble(this.config, "blocks_per_energy");
        this.keepMomentum = Configs.requireBoolean(this.config, "keep_momentum");
        this.fallSlowTicks = Configs.requireInt(this.config, "fall_slow_ticks");
        this.stallFallSpeed = Configs.requireDouble(this.config, "stall_fall_speed");
        this.oncePerAirtime = Configs.requireBoolean(this.config, "once_per_airtime");
        if (fallSlowTicks < 0) {
            throw new IllegalStateException("SatoBlink fall_slow_ticks must be >= 0, got " + fallSlowTicks);
        }
        if (!(stallFallSpeed >= 0)) {
            throw new IllegalStateException("SatoBlink stall_fall_speed must be >= 0, got " + stallFallSpeed);
        }
        if (!(drainPerTick > 0)) {
            throw new IllegalStateException("SatoBlink drain_per_tick must be > 0, got " + drainPerTick);
        }
        if (!(minEnergy >= 0)) {
            throw new IllegalStateException("SatoBlink min_energy must be >= 0, got " + minEnergy);
        }
        if (!(blocksPerEnergy > 0)) {
            throw new IllegalStateException("SatoBlink blocks_per_energy must be > 0, got " + blocksPerEnergy);
        }
        this.chargeSound = SoundEffect.optional(this.config, "visuals.charge_sound");
        this.readySound = new SoundEffect(Configs.requireSection(this.config, "visuals.ready_sound"));
        this.blinkSound = SoundEffect.optional(this.config, "visuals.blink_sound");
        this.chargeVisual = VisualEffect.optional(this.config, "visuals.charge_visual");
        this.departVisual = VisualEffect.optional(this.config, "visuals.depart_visual");
        this.trailVisual = VisualEffect.optional(this.config, "visuals.trail_visual");
        this.arriveVisual = VisualEffect.optional(this.config, "visuals.arrive_visual");
    }

    @Override
    protected boolean canUse(Hero hero) {
        return !charging && !(oncePerAirtime && spentInAir);
    }

    /** Not ready on the passive card while charging, already spent in mid-air, or below min_energy. */
    @Override
    public boolean isDeployed(Hero hero) {
        return charging
                || (oncePerAirtime && spentInAir)
                || hero.getEnergy().getCurrentEnergy() < minEnergy;
    }

    @Override
    public void perform(Hero hero) {
        charging = true;
        drained = 0;
        readyAnnounced = false;
        chargeTicks = 0;
        double currentFall = Math.max(0.0, -hero.getController().getVelocity().getY());
        maxInitialFall = Math.max(stallFallSpeed, currentFall);
        hero.getEnergy().blockRegen(this);
        hero.getMobility().blockJumps(hero, this);
        chargeSound.play(hero.getController().getLocation(), hero.getController());
    }

    @Override
    public void onKnockbackTaken(Hero hero, Entity source, Vector knockback) {
        if (!charging) return;
        // Let incoming knockback act freely, then smoothly brake any new downward velocity into the stall again.
        chargeTicks = 0;
        double downward = Math.max(0.0, -(hero.getController().getVelocity().getY() + knockback.getY()));
        maxInitialFall = Math.max(stallFallSpeed, Math.max(maxInitialFall, downward));
    }

    @Override
    protected void onTick(Hero hero) {
        if (spentInAir && !hero.isRespawning() && !hero.isEliminated()
                && WallDetection.isGrounded(hero.getController().getEntity())) {
            spentInAir = false;
        }
        if (!charging) return;
        if (hero.isRespawning() || hero.isEliminated()
                || hero.status().blocks(StatusEffects.Restriction.ABILITIES)) {
            cancel(hero);
            return;
        }

        Controller controller = hero.getController();
        if (!controller.isSneaking()) {
            release(hero);
            return;
        }

        applyFallStall(controller);

        float take = (float) Math.min(drainPerTick, hero.getEnergy().getCurrentEnergy());
        if (take > 0) {
            hero.getEnergy().changeEnergy(-take);
            drained += take;
        }
        if (!readyAnnounced && drained >= minEnergy) {
            readyAnnounced = true;
            readySound.play(controller.getLocation(), controller);
        }
        chargeVisual.play(controller.getLocation().add(0, 1, 0));
        showLandingPreview(hero, controller);
    }

    private void showLandingPreview(Hero hero, Controller controller) {
        if (!(controller.getEntity() instanceof Player viewer)) return;
        boolean ready = drained >= minEnergy;
        double previewDist = Math.max(minEnergy, drained) * blocksPerEnergy;
        Location target = computeTarget(hero, previewDist);
        Particle.DustOptions dust = ready ? LANDING_READY : LANDING_CHARGING;

        int ringPoints = 14;
        double ringRadius = 0.55;
        for (int i = 0; i < ringPoints; i++) {
            double angle = 2.0 * Math.PI * i / ringPoints;
            viewer.spawnParticle(Particle.DUST,
                    target.getX() + Math.cos(angle) * ringRadius,
                    target.getY() + 0.1,
                    target.getZ() + Math.sin(angle) * ringRadius,
                    1, 0, 0, 0, 0, dust);
        }
        if (ready) {
            for (double y = 0.2; y <= 1.7; y += 0.5) {
                viewer.spawnParticle(Particle.END_ROD,
                        target.getX(), target.getY() + y, target.getZ(),
                        1, 0.03, 0.03, 0.03, 0.0);
            }
        }
    }

    private Location computeTarget(Hero hero, double distance) {
        Controller controller = hero.getController();
        LivingEntity entity = controller.getEntity();
        Location from = controller.getLocation();
        Vector direction = controller.getEyeLocation().getDirection().normalize();

        double reach = PracticeManager.clampPracticeRange(hero, from, direction, distance);
        Location to = from.clone().add(direction.clone().multiply(reach));
        Location blocked = WallDetection.sweepClearPath(
                from.getWorld(), from, to, entity.getWidth(), entity.getHeight(), SWEEP_STEP);
        return blocked != null ? blocked : to;
    }

    private void applyFallStall(Controller controller) {
        if (WallDetection.isGrounded(controller.getEntity())) return;
        Vector vel = controller.getVelocity();
        if (vel.getY() >= 0) return;

        chargeTicks++;
        double t = fallSlowTicks > 0 ? Math.min(1.0, chargeTicks / (double) fallSlowTicks) : 1.0;
        double cap = maxInitialFall + (stallFallSpeed - maxInitialFall) * t;
        if (-vel.getY() > cap) {
            vel.setY(-cap);
            controller.setVelocity(vel);
        }
        controller.setFallDistance(0f);
    }

    private void release(Hero hero) {
        if (drained < minEnergy) {
            cancel(hero);
            return;
        }
        endCharge(hero);
        blink(hero, drained * blocksPerEnergy);
        spentInAir = true;
        resolveCooldown(hero);
    }

    private void endCharge(Hero hero) {
        charging = false;
        hero.getEnergy().unblockRegen(this);
        hero.getMobility().unblockJumps(hero, this);
    }

    /** Ends a charge with no teleport and no cooldown, and gives back the energy it drained. */
    private void cancel(Hero hero) {
        endCharge(hero);
        hero.getEnergy().changeEnergy((float) drained);
        drained = 0;
        cancelDeferredCooldown();
    }

    private void blink(Hero hero, double distance) {
        Controller controller = hero.getController();
        LivingEntity entity = controller.getEntity();
        Location from = controller.getLocation();
        Vector momentum = controller.getVelocity();
        Location target = computeTarget(hero, distance);

        Location chest = from.clone().add(0, entity.getHeight() / 2, 0);
        departVisual.play(chest);
        WallDetection.safeTeleport(controller, target);
        controller.setVelocity(keepMomentum ? momentum : new Vector(0, 0, 0));

        Location arrivedChest = target.clone().add(0, entity.getHeight() / 2, 0);
        trailVisual.play(chest, arrivedChest);
        arriveVisual.play(arrivedChest);
        blinkSound.play(target, controller);
    }

    @Override
    public void onDeath(Hero hero) {
        super.onDeath(hero);
        if (charging) cancel(hero);
        spentInAir = false;
    }

    @Override
    public void onOwnerLost(Hero hero) {
        super.onOwnerLost(hero);
        if (charging) cancel(hero);
    }
}
