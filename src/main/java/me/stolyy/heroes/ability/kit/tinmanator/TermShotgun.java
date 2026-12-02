package me.stolyy.heroes.ability.kit.tinmanator;

import me.stolyy.heroes.ability.Ammo;
import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.physics.VectorUtil;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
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
 * Shotgun (PRIMARY). Buckshot only - he's meant to close in, not trade at range. A tube of
 * {@code tube_size} shells, shown as the hotbar stack. It reloads one shell at a time
 * ({@code shell_load_time} each) - starting when the tube runs dry, or after {@code reload_delay}
 * without firing while it isn't full - until it's full or he fires. Firing mid-reload cancels it and
 * shoots what's loaded; if a shell is halfway in, it's seated first and the shot goes off
 * {@code cancel_delay} later. {@code cooldown} is the time between shots.
 *
 * <p>Each shot is a cone {@code buck_range} long ({@code buck_cone} wide at the end). Within
 * {@code buck_falloff_range} everyone takes {@code damage}/{@code knockback}, falling off to
 * {@code buck_min_mult} of it at that range; beyond it, out to the end of the cone, only a sliver
 * ({@code buck_far_mult}). Point blank hurts.
 *
 * <p>On the motorcycle he spin-cocks it one-handed: {@code bike_cooldown_reduction} off the time between shots, and
 * after each shot the gun in his hand flips round once - the pack's three spin frames
 * ({@code tinmanator_spin1..3_<skin>}, first-person turns of 81, 180 and 314 degrees), {@link #SPIN_FRAME_TICKS} each.
 */
public class TermShotgun extends BaseAbility {
    private static final Object SPIN_KEY = new Object();
    private static final int SPIN_FRAME_TICKS = 2;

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
    private int spinTick = -1;     // ticks into the flip after a shot on the bike (-1 = not flipping)
    private String restoreKey;     // the gun's own model key, put back when the flip ends
    /** The hotbar reads the shell count from this (the tube itself is run here, not by the ammo system). */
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

    /** Q (Reload): start topping the tube up now. */
    void manualReload(Hero hero) {
        if (shells >= tubeSize || reloading || pendingShot >= 0) return;
        reloading = true;
        loadProgress = 0;
    }

    @Override
    protected boolean canUse(Hero hero) {
        if (pendingShot >= 0) return false; // a shot is already on its way
        if (shells > 0) return true;
        // Empty: keep (or start) loading.
        if (!reloading) {
            reloading = true;
            loadProgress = 0;
        }
        if (emptyClickWait <= 0) { // holding the trigger asks every tick - click now and then
            emptySound.play(hero.getController().getLocation(), hero.getController());
            emptyClickWait = 8;
        }
        return false;
    }

    @Override
    public void perform(Hero hero) {
        if (reloading && loadProgress > 0) {
            // A shell is halfway in: seat it, then fire a moment later.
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
        reloading = false; // shooting cancels the reload
        loadProgress = 0;
        fire(hero);
    }

    private void fire(Hero hero) {
        if (shells <= 0) return;
        setShells(shells - 1);
        sinceShot = 0;
        fireBuckshot(hero);
        if (spinCocking && hero.getController() != null) {
            spinCockSound.play(hero.getController().getLocation());
            startSpin(hero);
        }
    }

    /** On the bike the time between shots is shorter (he spin-cocks it). */
    private void updateSpinCock(Hero hero) {
        boolean onBike = !hero.isRespawning() && hero.findAbility(Motorcycle.class).map(Motorcycle::isRiding).orElse(false);
        if (onBike == spinCocking) return;
        spinCocking = onBike;
        if (onBike) cooldown.addDurationFlat(SPIN_KEY, -bikeCooldownReductionMs);
        else cooldown.removeDurationModifier(SPIN_KEY);
    }

    /** The held shotgun's model key, if he's holding it (its own key or a spin frame). */
    private static String heldKey(org.bukkit.inventory.ItemStack item) {
        if (item == null || item.getType().isAir()) return null;
        var cmd = item.getData(io.papermc.paper.datacomponent.DataComponentTypes.CUSTOM_MODEL_DATA);
        if (cmd == null || cmd.strings().isEmpty()) return null;
        String key = cmd.strings().get(0);
        return key.startsWith("tinmanator_item_") || key.startsWith("tinmanator_spin") ? key : null;
    }

    private void startSpin(Hero hero) {
        LivingEntity e = hero.getController().getEntity();
        if (e == null || e.getEquipment() == null) return;
        String key = heldKey(e.getEquipment().getItemInMainHand());
        if (key == null) return;
        if (restoreKey == null || key.startsWith("tinmanator_item_")) restoreKey = key;
        spinTick = 0;
    }

    /** Shows frame {@code frame} (1-3), or the gun itself (0). */
    private void showFrame(Hero hero, int frame) {
        if (restoreKey == null || hero.getController() == null) return;
        LivingEntity e = hero.getController().getEntity();
        if (e == null || e.getEquipment() == null) return;
        org.bukkit.inventory.ItemStack item = e.getEquipment().getItemInMainHand();
        if (heldKey(item) == null) return; // switched off the gun - leave it
        String key = frame == 0 ? restoreKey : restoreKey.replace("tinmanator_item_", "tinmanator_spin" + frame + "_");
        item.setData(io.papermc.paper.datacomponent.DataComponentTypes.CUSTOM_MODEL_DATA,
                io.papermc.paper.datacomponent.item.CustomModelData.customModelData().addString(key).build());
        e.getEquipment().setItemInMainHand(item);
    }

    private void stopSpin(Hero hero) {
        if (spinTick >= 0) showFrame(hero, 0);
        spinTick = -1;
    }

    @Override
    protected void onTick(Hero hero) {
        updateSpinCock(hero);
        if (spinTick >= 0) { // the flip: frame 1, 2, 3, then the gun again
            int frame = spinTick / SPIN_FRAME_TICKS + 1;
            if (spinTick % SPIN_FRAME_TICKS == 0) showFrame(hero, frame > 3 ? 0 : frame);
            if (frame > 3) spinTick = -1;
            else spinTick++;
        }
        sinceShot++;
        if (emptyClickWait > 0) emptyClickWait--;
        if (pendingShot > 0 && --pendingShot == 0) {
            pendingShot = -1;
            if (!hero.isRespawning()) fire(hero);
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
        setShells(tubeSize); // respawn loaded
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

        for (LivingEntity victim : Hitbox.cone(eye, dir, buckCone, buckRange)
                .exclude(self).excludeTeammates(self).checkWalls(true).pierce(true).get()) {
            double d = victim.getLocation().add(0, victim.getHeight() / 2, 0).distance(eye);
            double mult;
            if (d <= buckFalloffRange) {
                double t = Math.max(0, d / buckFalloffRange);
                mult = 1 - t * (1 - buckMinMult);
            } else {
                mult = buckFarMult; // the spread has opened up: stray pellets
            }
            hit(hero, victim).damage(damage * mult).knockback(knockback * mult).direction(dir).execute();
            hitSound.play(victim.getEyeLocation(), controller);
        }

        // Pellets, the flash and the smoke.
        Location muzzle = eye.clone().add(dir.clone().multiply(0.9)).add(0, -0.15, 0);
        for (int i = 0; i < pellets; i++) {
            Vector pd = VectorUtil.randomSpread(dir, pelletSpread);
            RayTraceResult wall = world.rayTraceBlocks(muzzle, pd, buckRange, FluidCollisionMode.NEVER, true);
            double reach = wall != null ? wall.getHitPosition().distance(muzzle.toVector()) : buckRange;
            for (double s = 0.6; s < reach; s += 0.9) {
                world.spawnParticle(Particle.CRIT, muzzle.clone().add(pd.clone().multiply(s)), 1, 0, 0, 0, 0);
            }
            if (wall != null) world.spawnParticle(Particle.SMOKE, wall.getHitPosition().toLocation(world), 2, 0.05, 0.05, 0.05, 0.01);
        }
        world.spawnParticle(Particle.FLAME, muzzle, 6, 0.08, 0.08, 0.08, 0.04);
        world.spawnParticle(Particle.LARGE_SMOKE, muzzle, 4, 0.1, 0.1, 0.1, 0.02);
        buckSound.play(eye, controller);
    }
}
