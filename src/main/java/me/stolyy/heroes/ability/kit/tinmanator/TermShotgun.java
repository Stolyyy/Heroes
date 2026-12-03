package me.stolyy.heroes.ability.kit.tinmanator;

import me.stolyy.heroes.ability.Ammo;
import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.mechanics.StatusEffects;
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
 * Shotgun (PRIMARY). Tube-fed buckshot that reloads one shell at a time — firing mid-reload
 * cancels the reload and fires after seating any in-progress shell. Riding the motorcycle speeds
 * up the cycle and plays the 3-frame spin-cock model animation on slot 0.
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

    private final double buckRange, buckFalloffRange, buckCone, buckMinMult, buckFarMult, pelletSpread;
    private final int pellets;
    private final int tubeSize, shellLoadTicks, reloadDelayTicks, cancelDelayTicks;
    private final double bikeCooldownReductionMs;
    private final SoundEffect buckSound, hitSound, shellSound, emptySound, spinCockSound;

    private int shells;
    private boolean reloading;
    private int loadProgress;     // ticks into the shell going in now
    private int sinceShot = 1000; // ticks since the last shot
    private int pendingShot = -1; // ticks until a shot held up by a shell being seated
    private int emptyClickWait;
    private boolean spinCocking;
    private int spinTick = -1;    // ticks into the flip after a shot on the bike (-1 = not flipping)
    /** Hotbar reads shell count from this; the tube state itself is managed here. */
    private final Ammo display;

    public TermShotgun(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.buckRange = Configs.requireDouble(this.config, "buck_range");
        this.buckFalloffRange = Configs.requireDouble(this.config, "buck_falloff_range");
        this.buckCone = Configs.requireDouble(this.config, "buck_cone");
        this.buckMinMult = Configs.requireDouble(this.config, "buck_min_mult");
        this.buckFarMult = Configs.requireDouble(this.config, "buck_far_mult");
        this.pellets = Configs.requireInt(this.config, "pellets");
        this.pelletSpread = Configs.requireDouble(this.config, "pellet_spread");
        this.tubeSize = Math.max(1, Configs.requireInt(this.config, "tube_size"));
        this.shellLoadTicks = Math.max(1, (int) Math.round(Configs.requireDouble(this.config, "shell_load_time") * 20));
        this.reloadDelayTicks = (int) Math.round(Configs.requireDouble(this.config, "reload_delay") * 20);
        this.cancelDelayTicks = Math.max(0, (int) Math.round(Configs.requireDouble(this.config, "cancel_delay") * 20));
        this.bikeCooldownReductionMs = Configs.requireDouble(this.config, "bike_cooldown_reduction") * 1000;
        this.buckSound = SoundEffect.optional(this.config, "visuals.buck_sound");
        this.hitSound = SoundEffect.optional(this.config, "visuals.hit_sound");
        this.shellSound = SoundEffect.optional(this.config, "visuals.shell_sound");
        this.emptySound = SoundEffect.optional(this.config, "visuals.empty_sound");
        this.spinCockSound = SoundEffect.optional(this.config, "visuals.spin_cock_sound");
        // POWER mode never refills on its own - it only carries the count for the hotbar.
        this.display = new Ammo(Ammo.Mode.POWER, tubeSize, 0, null);
        this.shells = tubeSize;
        display.setAmmo(shells);
    }

    @Override
    public Ammo getAmmo() {
        return display;
    }

    private void setShells(int n) {
        shells = Math.max(0, Math.min(tubeSize, n));
        display.setAmmo(shells);
    }

    boolean canManualReload() {
        return shells < tubeSize && !reloading && pendingShot < 0;
    }

    /** Q (Reload): start topping the tube up now. */
    void manualReload() {
        if (!canManualReload()) return;
        reloading = true;
        loadProgress = 0;
    }

    @Override
    protected boolean canUse(Hero hero) {
        if (pendingShot >= 0) return false;
        if (shells > 0) return true;
        if (!reloading) {
            reloading = true;
            loadProgress = 0;
        }
        if (emptyClickWait <= 0) {
            emptySound.play(hero.getController().getLocation(), hero.getController());
            emptyClickWait = 8;
        }
        return false;
    }

    @Override
    public void perform(Hero hero) {
        if (reloading && loadProgress > 0) {
            setShells(shells + 1);
            shellSound.play(hero.getController().getLocation(), hero.getController());
            reloading = false;
            loadProgress = 0;
            pendingShot = cancelDelayTicks;
            if (pendingShot == 0) {
                pendingShot = -1;
                fire(hero);
            }
            return;
        }
        reloading = false;
        loadProgress = 0;
        fire(hero);
    }

    private void fire(Hero hero) {
        Controller controller = hero.getController();
        if (shells <= 0 || controller == null || controller.getEntity() == null) return;
        setShells(shells - 1);
        sinceShot = 0;
        fireBuckshot(hero);
        if (spinCocking) {
            spinCockSound.play(controller.getLocation());
            spinTick = 0;
        }
    }

    private void updateSpinCock(Hero hero) {
        boolean onBike = !hero.isRespawning() && hero.findAbility(Motorcycle.class).map(Motorcycle::isRiding).orElse(false);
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
            int frame = spinTick / SPIN_FRAME_TICKS + 1;
            if (spinTick % SPIN_FRAME_TICKS == 0) showFrame(hero, frame > 3 ? 0 : frame);
            if (frame > 3) spinTick = -1;
            else spinTick++;
        }
        sinceShot++;
        if (emptyClickWait > 0) emptyClickWait--;
        if (pendingShot > 0 && --pendingShot == 0) {
            pendingShot = -1;
            Controller c = hero.getController();
            if (!hero.isRespawning()
                    && c != null && c.getEntity() != null
                    && !hero.status().blocks(StatusEffects.Restriction.ABILITIES)
                    && !hero.isPrimarySuppressed()) {
                fire(hero);
            }
        }
        if (pendingShot >= 0) return;

        if (!reloading && shells < tubeSize && (shells == 0 || sinceShot >= reloadDelayTicks)) {
            reloading = true;
            loadProgress = 0;
        }
        if (!reloading) return;
        if (++loadProgress >= shellLoadTicks) {
            loadProgress = 0;
            setShells(shells + 1);
            if (hero.getController() != null) shellSound.play(hero.getController().getLocation(), hero.getController());
            if (shells >= tubeSize) reloading = false;
        }
    }

    @Override
    public void onDeath(Hero hero) {
        super.onDeath(hero);
        setShells(tubeSize);
        reloading = false;
        loadProgress = 0;
        pendingShot = -1;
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
            double clampedCone = buckRange > 0 ? buckCone * (clampedRange / buckRange) : buckCone;
            for (LivingEntity victim : Hitbox.cone(eye, dir, clampedCone, clampedRange)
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
