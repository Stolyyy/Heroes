package me.stolyy.heroes.ability.kit.tinmanator;

import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.physics.VectorUtil;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.CosmeticManager;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.ParticleBuilder;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

/**
 * Shotgun (PRIMARY). Standard CLIP-ammo buckshot (reloaded automatically on empty or with Q via
 * {@link BaseAbility}'s standard {@code ammo:} block). Riding the motorcycle speeds up the fire
 * cycle and plays the 3-frame spin-cock model animation on slot 0.
 */
public class TermShotgun extends BaseAbility {
    private static final Object SPIN_KEY = new Object();
    private static final int SPIN_FRAME_TICKS = 2;

    private static final ParticleBuilder PELLET_CRIT = ParticleBuilder.of(Particle.CRIT).count(1);
    private static final ParticleBuilder PELLET_WALL_SMOKE = ParticleBuilder.of(Particle.SMOKE)
            .count(2).offset(0.05, 0.05, 0.05).extra(0.01);
    private static final ParticleBuilder MUZZLE_FLAME = ParticleBuilder.of(Particle.FLAME)
            .count(6).offset(0.08, 0.08, 0.08).extra(0.04);
    private static final ParticleBuilder MUZZLE_SMOKE = ParticleBuilder.of(Particle.LARGE_SMOKE)
            .count(4).offset(0.1, 0.1, 0.1).extra(0.02);

    private final double buckRange, buckFalloffRange, buckNearRadius, buckCone, buckMinMult, buckFarMult, pelletSpread;
    private final int pellets;
    private final double bikeCooldownReductionMs;
    private final SoundEffect buckSound, hitSound, spinCockSound;

    private boolean spinCocking;
    private int spinTick = -1; // ticks into the flip after a shot on the bike (-1 = not flipping)

    public TermShotgun(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.buckRange = Configs.requireDouble(this.config, "buck_range");
        this.buckFalloffRange = Configs.requireDouble(this.config, "buck_falloff_range");
        this.buckNearRadius = Configs.requireDouble(this.config, "buck_near_radius");
        this.buckCone = Configs.requireDouble(this.config, "buck_cone");
        this.buckMinMult = Configs.requireDouble(this.config, "buck_min_mult");
        this.buckFarMult = Configs.requireDouble(this.config, "buck_far_mult");
        this.pellets = Configs.requireInt(this.config, "pellets");
        this.pelletSpread = Configs.requireDouble(this.config, "pellet_spread");
        this.bikeCooldownReductionMs = Configs.requireDouble(this.config, "bike_cooldown_reduction") * 1000;
        this.buckSound = SoundEffect.optional(this.config, "visuals.buck_sound");
        this.hitSound = SoundEffect.optional(this.config, "visuals.hit_sound");
        this.spinCockSound = SoundEffect.optional(this.config, "visuals.spin_cock_sound");
    }

    @Override
    protected boolean canUse(Hero hero) {
        return !Kebabercycle.isBusy(hero);
    }

    @Override
    public void perform(Hero hero) {
        Controller controller = hero.getController();
        fireBuckshot(hero);
        if (spinCocking) {
            spinCockSound.play(controller.getLocation());
            spinTick = 0;
        }
    }

    private void updateSpinCock(Hero hero) {
        boolean onBike = !hero.isRespawning()
                && !Kebabercycle.isBusy(hero)
                && hero.findAbility(Motorcycle.class).map(Motorcycle::isRiding).orElse(false);
        if (onBike == spinCocking) return;
        spinCocking = onBike;
        if (onBike) cooldown.addDurationFlat(SPIN_KEY, -bikeCooldownReductionMs);
        else cooldown.removeDurationModifier(SPIN_KEY);
    }

    /** Shows spin frame 1-3 on hotbar slot 0, or restores the default weapon model when {@code frame == 0}. */
    private void showFrame(Hero hero, int frame) {
        String texture = frame == 0 ? CosmeticManager.defaultHeldTexture(hero) : "spin" + frame;
        CosmeticManager.setHeldModel(hero, texture);
    }

    private void stopSpin(Hero hero) {
        spinTick = -1;
        CosmeticManager.setHeldModel(hero, CosmeticManager.defaultHeldTexture(hero));
    }

    @Override
    protected void onTick(Hero hero) {
        updateSpinCock(hero);
        if (spinTick >= 0) {
            if (Kebabercycle.isBusy(hero)) {
                stopSpin(hero);
                return;
            }
            int frame = spinTick / SPIN_FRAME_TICKS + 1;
            if (spinTick % SPIN_FRAME_TICKS == 0) showFrame(hero, frame > 3 ? 0 : frame);
            if (frame > 3) spinTick = -1;
            else spinTick++;
        }
    }

    @Override
    public void onDeath(Hero hero) {
        super.onDeath(hero);
        stopSpin(hero);
        spinCocking = false;
        cooldown.removeDurationModifier(SPIN_KEY);
    }

    @Override
    public void onOwnerLost(Hero hero) {
        super.onOwnerLost(hero);
        stopSpin(hero);
        spinCocking = false;
        cooldown.removeDurationModifier(SPIN_KEY);
    }

    private void fireBuckshot(Hero hero) {
        Controller controller = hero.getController();
        Location eye = controller.getEyeLocation();
        World world = eye.getWorld();
        Vector dir = eye.getDirection().normalize();
        LivingEntity self = controller.getEntity();

        double clampedRange = PracticeManager.clampPracticeRange(hero, eye, dir, buckRange);
        if (clampedRange > 0) {
            double clampedCone = buckNearRadius + (buckCone - buckNearRadius) * (clampedRange / buckRange);
            for (LivingEntity victim : Hitbox.cone(eye, dir, buckNearRadius, clampedCone, clampedRange)
                    .exclude(self)
                    .excludeTeammates(self)
                    .filter(v -> PracticeManager.isWithinPracticeBounds(hero, v.getLocation()))
                    .checkWalls(true)
                    .pierce(true)
                    .get()) {
                double d = victim.getLocation().add(0, victim.getHeight() / 2, 0).distance(eye);
                double mult;
                if (d <= buckFalloffRange) {
                    double t = Math.max(0, d / buckFalloffRange);
                    mult = 1 - t * (1 - buckMinMult);
                } else {
                    mult = buckFarMult;
                }
                if (hit(hero, victim).damage(damage * mult).knockback(knockback * mult).direction(dir).execute()) {
                    hitSound.play(victim.getEyeLocation(), controller);
                }
            }
        }

        Location muzzle = eye.clone().add(dir.clone().multiply(0.9)).add(0, -0.15, 0);
        if (PracticeManager.isWithinPracticeBounds(hero, muzzle)) {
            for (int i = 0; i < pellets; i++) {
                Vector pd = VectorUtil.randomSpread(dir, pelletSpread);
                double maxPelletRange = PracticeManager.clampPracticeRange(hero, muzzle, pd, buckRange);
                if (maxPelletRange <= 0) continue;
                RayTraceResult wall = world.rayTraceBlocks(muzzle, pd, maxPelletRange, FluidCollisionMode.NEVER, true);
                double reach = wall != null ? wall.getHitPosition().distance(muzzle.toVector()) : maxPelletRange;
                for (double s = 0.6; s < reach; s += 0.9) {
                    PELLET_CRIT.spawn(muzzle.clone().add(pd.clone().multiply(s)));
                }
                if (wall != null) {
                    PELLET_WALL_SMOKE.spawn(wall.getHitPosition().toLocation(world));
                }
            }
            MUZZLE_FLAME.spawn(muzzle);
            MUZZLE_SMOKE.spawn(muzzle);
        }
        buckSound.play(eye, controller);
    }
}
