package me.stolyy.heroes.ability.kit.mrmonster;

import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.HeroManager;
import me.stolyy.heroes.hero.mechanics.StatusEffects;
import me.stolyy.heroes.physics.Interactions;
import me.stolyy.heroes.physics.WallDetection;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.util.GameConfigManager;
import me.stolyy.heroes.vfx.cosmetic.CosmeticManager;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.CraterEffect;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import me.stolyy.heroes.vfx.effect.VisualEffect;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.BlockFace;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDismountEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Mr. Monster's ultimate ({@code type: monstergrab}, "Snatch"): arms for {@code arm_duration}, or until
 * his next landed jab or death ({@code cooldown_starts: RESOLVE}, so dying while armed burns the cooldown).
 * While armed his jab is {@code armed_jab_radius} wide and the hotbar item is marked with glint + armed
 * text. A jab on anyone riding something hits normally and leaves him armed. Carried victims get
 * third-party targeting immunity (via {@code GameManager.canTarget}), and are released before the throw's
 * damage and health-scaled knockback are applied. The throw happens by itself {@code throw_window_ticks}
 * after the grab, exactly along his aim; only a steep aim down with no ground there to throw into is raised, to
 * {@code throw_void_max_down_deg} below level.
 *
 * <p>A thrown victim who reaches a wall, ceiling or floor while still moving fast slams into it
 * ({@code wall_slam}): one extra hit that pops them off the surface, a crater where they struck, and a
 * daze if there is ground below them. A floor only counts when they come down on it at
 * {@code wall_slam.floor_min_angle_deg} or steeper, so a level throw is not cut short by the ground under it.
 */
public class MonsterGrab extends BaseAbility {
    private static final Set<UUID> GRABBED = ConcurrentHashMap.newKeySet();
    /** Slack on the look-ahead for a wall, past the victim's own half width and this tick's travel. */
    private static final double SLAM_REACH_PAD = 0.3;

    private final int armDurationTicks;
    private final double armedJabRadius;
    private final int throwWindowTicks;
    private final double carryDamageTakenMult;
    private final double throwDamage;
    private final double throwKnockback;
    private final double throwLift;
    private final double throwHealthScaling;
    private final double throwDownGroundRange;
    private final double throwVoidMaxDownDeg;
    private final SoundEffect activationSound;
    private final SoundEffect grabSound;
    private final SoundEffect throwSound;
    private final StatusEffects.Spec victimStatus;
    private final StatusEffects.Spec selfStatus;
    private final int slamWindowTicks;
    private final double slamMinSpeed;
    private final double slamFloorMinAngleDeg;
    private final double slamDamage;
    private final double slamPopUp;
    private final double slamPopAway;
    private final StatusEffects.Spec slamDaze;
    private final SoundEffect slamSound;
    private final VisualEffect slamVisual;
    private final CraterEffect slamCrater;
    private final double slamCraterRadius;

    private boolean armed;
    private int armTicksLeft;
    private boolean grabbing;
    private LivingEntity victim;
    private int throwTicksLeft;

    /** The victim of the last throw while they can still slam into a wall or floor, with where they were last tick. */
    private LivingEntity thrown;
    private Location thrownLastPos;
    private int slamTicksLeft;

    public static void initialize() {
        Bukkit.getPluginManager().registerEvents(new DismountListener(), Heroes.getInstance());
    }

    public static void clear() {
        GRABBED.clear();
    }

    public static boolean isGrabbedVictim(UUID uuid) {
        return GRABBED.contains(uuid);
    }

    /**
     * Takes a dying player off Mr. Monster's shoulder. Death moves them before their hero reads as respawning or
     * eliminated, and {@link DismountListener} would cancel the dismount that move needs.
     */
    public static void freeDyingVictim(LivingEntity victim) {
        if (GRABBED.remove(victim.getUniqueId())) victim.leaveVehicle();
    }

    /** Heroes never die the vanilla way: a killed one stays valid while it waits to respawn or spectates. */
    static boolean isGone(LivingEntity entity) {
        if (entity.isDead() || !entity.isValid()) return true;
        Hero entityHero = HeroManager.getHero(entity);
        return entityHero != null && (entityHero.isRespawning() || entityHero.isEliminated());
    }

    /** Prevents grabbed victims from sneaking off Mr. Monster's shoulder mid-grab, unless the carrier is dying/respawning. */
    public static class DismountListener implements Listener {
        @EventHandler
        public void onDismount(EntityDismountEvent event) {
            if (!(event.getEntity() instanceof Player victim) || !isGrabbedVictim(victim.getUniqueId())) {
                return;
            }
            Hero carrier = HeroManager.getHero(event.getDismounted().getUniqueId());
            if (carrier != null && (carrier.isRespawning() || carrier.isEliminated())) {
                GRABBED.remove(victim.getUniqueId());
                return;
            }
            event.setCancelled(true);
        }
    }

    public MonsterGrab(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.armDurationTicks = (int) Math.round(Configs.requireDouble(this.config, "arm_duration") * Heroes.TICKS_PER_SECOND);
        this.armedJabRadius = Configs.requireDouble(this.config, "armed_jab_radius");
        this.throwWindowTicks = Configs.requireInt(this.config, "throw_window_ticks");
        this.carryDamageTakenMult = Configs.requireDouble(this.config, "carry_damage_taken_mult");
        this.throwDamage = Configs.requireDouble(this.config, "throw_damage");
        this.throwKnockback = Configs.requireDouble(this.config, "throw_knockback");
        this.throwLift = Configs.requireDouble(this.config, "throw_lift");
        this.throwHealthScaling = Configs.requireDouble(this.config, "throw_health_scaling");
        this.throwDownGroundRange = Configs.requireDouble(this.config, "throw_down_ground_range");
        this.throwVoidMaxDownDeg = Configs.requireDouble(this.config, "throw_void_max_down_deg");
        this.activationSound = new SoundEffect(Configs.requireSection(this.config, "visuals.activation_sound"));
        this.grabSound = new SoundEffect(Configs.requireSection(this.config, "visuals.grab_sound"));
        this.throwSound = new SoundEffect(Configs.requireSection(this.config, "visuals.throw_sound"));
        this.victimStatus = StatusEffects.Spec.fromConfigIndefinite(this.config, "victim_status");
        this.selfStatus = StatusEffects.Spec.fromConfigIndefinite(this.config, "self_status");
        this.slamWindowTicks = Configs.requireInt(this.config, "wall_slam.window_ticks");
        this.slamMinSpeed = Configs.requireDouble(this.config, "wall_slam.min_speed");
        this.slamFloorMinAngleDeg = Configs.requireDouble(this.config, "wall_slam.floor_min_angle_deg");
        this.slamDamage = Configs.requireDouble(this.config, "wall_slam.damage");
        this.slamPopUp = Configs.requireDouble(this.config, "wall_slam.pop_up");
        this.slamPopAway = Configs.requireDouble(this.config, "wall_slam.pop_away");
        this.slamDaze = StatusEffects.Spec.fromConfig(this.config, "wall_slam.daze");
        this.slamSound = new SoundEffect(Configs.requireSection(this.config, "visuals.slam_sound"));
        this.slamVisual = new VisualEffect(Configs.requireSection(this.config, "visuals.slam_visual"));
        this.slamCrater = new CraterEffect(Configs.requireSection(this.config, "visuals.slam_crater"));
        this.slamCraterRadius = Configs.requireDouble(this.config, "visuals.slam_crater.radius");
    }

    @Override
    protected boolean canUse(Hero hero) {
        // Claude #2: pressing 3 while armed or grabbing does nothing.
        return !grabbing && !armed && super.canUse(hero);
    }

    @Override
    public void perform(Hero hero) {
        armed = true;
        armTicksLeft = armDurationTicks;
        setArmedHotbarMarker(hero, true);
        hero.getCombat().addRadiusFlat(this, armedJabRadius - hero.getBaseStats().combat().jabRadius());
        activationSound.play(hero.getController().getLocation(), hero.getController());
        hero.getController().sendActionBar(GameConfigManager.getMessage("ability.monster-grab.armed"));
    }

    private void disarm(Hero hero) {
        if (!armed) return;
        armed = false;
        setArmedHotbarMarker(hero, false);
        hero.getCombat().removeRadiusModifier(this);
    }

    @Override
    public void onCosmeticsApplied(Controller controller) {
        Hero hero = HeroManager.getHero(controller.getUniqueId());
        if (hero != null && armed) {
            setArmedHotbarMarker(hero, true);
        }
    }

    @Override
    public void onJabHit(Hero hero, LivingEntity jabVictim) {
        if (!armed || grabbing || jabVictim.isInsideVehicle()) return;
        disarm(hero);
        startGrab(hero, jabVictim);
        resolveCooldown(hero);
    }

    private void startGrab(Hero hero, LivingEntity grabbed) {
        grabbing = true;
        victim = grabbed;
        throwTicksLeft = throwWindowTicks;

        GRABBED.add(grabbed.getUniqueId());
        hero.getController().addPassenger(grabbed);
        hero.getAttributes().addDamageTakenMultiplier(this, carryDamageTakenMult);

        StatusEffects.applyTo(hero.getController().getEntity(), selfStatus, this, hero, null);
        StatusEffects.applyTo(grabbed, victimStatus, this, hero, null);

        grabSound.play(hero.getController().getLocation(), hero.getController());
    }

    @Override
    protected void onTick(Hero hero) {
        tickWallSlam(hero);
        if (armed && !grabbing) {
            if (armDurationTicks > 0 && --armTicksLeft <= 0) {
                disarm(hero);
                resolveCooldown(hero);
            } else if (armDurationTicks > 0 && hero.getController() != null) {
                String seconds = String.format(Locale.ROOT, "%.1f", Math.max(0, armTicksLeft) / 20.0);
                hero.getController().showActionBarPrompt(GameConfigManager.getMessage(
                        "ability.monster-grab.armed-timer", Map.of("seconds", seconds)));
            }
        }
        if (!grabbing) return;

        if (hero.getController() == null || hero.getController().getEntity() == null
                || victim == null || isGone(victim)
                || !hero.getController().hasPassenger(victim)) {
            release(hero);
            return;
        }

        throwTicksLeft--;
        String seconds = String.format(Locale.ROOT, "%.1f", Math.max(0, throwTicksLeft) / 20.0);
        hero.getController().showActionBarPrompt(GameConfigManager.getMessage(
                "ability.monster-grab.throw-timer", Map.of("seconds", seconds)));
        if (throwTicksLeft <= 0) executeThrow(hero);
    }

    /**
     * Along his aim. Aiming down more steeply than {@code throw_void_max_down_deg} only counts with a real block in
     * {@code throw_down_ground_range} along it; otherwise it is raised to that angle, so nobody is thrown straight
     * down off the map.
     */
    private Vector throwDirection(Hero hero) {
        Location eye = hero.getController().getEyeLocation();
        if (eye.getPitch() > throwVoidMaxDownDeg
                && !WallDetection.hitsRealBlock(eye, eye.getDirection(), throwDownGroundRange)) {
            eye.setPitch((float) throwVoidMaxDownDeg);
        }
        return eye.getDirection();
    }

    private void executeThrow(Hero hero) {
        LivingEntity target = victim;
        Vector direction = throwDirection(hero);
        // Claude #3: release BEFORE applying the throw hit so GameManager.canTarget accepts it.
        release(hero);

        throwSound.play(hero.getController().getLocation(), hero.getController());
        hit(hero, target)
                .damage(throwDamage)
                .knockback(throwKnockback)
                .verticalKnockback(throwLift)
                .healthScaling(throwHealthScaling)
                .direction(direction)
                // The usual processing turns every near-level hit into a 22 degree pop, and the momentum of being
                // carried would be added on top: both take the throw off his crosshair.
                .processDirection(false)
                .additive(false)
                .execute();

        if (!isGone(target)) {
            thrown = target;
            thrownLastPos = target.getLocation();
            slamTicksLeft = slamWindowTicks;
        }
    }

    /**
     * Watches the thrown victim for the slam window. Hitting a wall or ceiling, or being driven steeply
     * into the floor, while still moving fast triggers the bonus slam impact.
     */
    private void tickWallSlam(Hero hero) {
        if (thrown == null) return;
        Location now = thrown.getLocation();
        if (slamTicksLeft-- <= 0 || isGone(thrown)
                || !now.getWorld().equals(thrownLastPos.getWorld())) {
            clearThrown();
            return;
        }
        Vector travel = now.toVector().subtract(thrownLastPos.toVector());
        thrownLastPos = now;
        double speed = travel.length();
        if (speed < slamMinSpeed) return;

        BoundingBox box = thrown.getBoundingBox();
        Vector dir = travel.clone().multiply(1.0 / speed);
        double reach = speed + Math.max(box.getWidthX(), box.getHeight()) / 2.0 + SLAM_REACH_PAD;
        RayTraceResult wall = WallDetection.rayTraceBlock(box.getCenter().toLocation(now.getWorld()), dir, reach);
        if (wall == null || wall.getHitBlock() == null || wall.getHitBlock().getType() == Material.BARRIER) {
            return;
        }
        if (wall.getHitBlockFace() == BlockFace.UP
                && Math.toDegrees(Math.atan2(-dir.getY(), Math.hypot(dir.getX(), dir.getZ()))) < slamFloorMinAngleDeg) {
            return;
        }

        LivingEntity slammed = thrown;
        Location impact = wall.getHitPosition().toLocation(now.getWorld());
        clearThrown();
        slamSound.play(impact, hero.getController());
        slamVisual.play(impact);
        slamCrater.play(impact, wall.getHitBlock(), wall.getHitBlockFace(), slamCraterRadius,
                at -> PracticeManager.isWithinPracticeBounds(hero, at));
        // Magnitude KB_DIVISOR along the raw direction comes out as exactly the pop's velocity.
        boolean accepted = hit(hero, slammed)
                .damage(slamDamage)
                .knockback(Interactions.KB_DIVISOR)
                .direction(slamPop(wall.getHitBlockFace()))
                .processDirection(false)
                .staticKnockback()
                .useMitigation(true)
                .useDealtMultiplier(false)
                .execute();
        // After the pop, which would end the daze, and only over ground: against the side of the map it would be a kill.
        if (accepted && !isGone(slammed) && WallDetection.hasFloorBelow(slammed.getLocation())) {
            StatusEffects.applyTo(slammed, slamDaze, this, hero, null);
        }
    }

    /** Up and off a wall, up off a floor, and only away from a ceiling. */
    private Vector slamPop(BlockFace surface) {
        if (surface == BlockFace.UP) return new Vector(0, slamPopUp, 0);
        Vector pop = surface.getDirection().multiply(slamPopAway);
        if (surface != BlockFace.DOWN) pop.setY(slamPopUp);
        return pop;
    }

    private void clearThrown() {
        thrown = null;
        thrownLastPos = null;
        slamTicksLeft = 0;
    }

    private void release(Hero hero) {
        if (!grabbing) return;
        grabbing = false;
        LivingEntity held = victim;
        victim = null;
        hero.getAttributes().removeDamageTakenModifier(this);
        if (held != null) {
            GRABBED.remove(held.getUniqueId());
            if (hero.getController() != null) hero.getController().removePassenger(held);
        }
        StatusEffects.removeAllFrom(this);
    }

    private void setArmedHotbarMarker(Hero hero, boolean showArmed) {
        Controller controller = hero.getController();
        if (controller == null || !controller.isPlayer()) return;
        ItemStack item = controller.getInventoryItem(CosmeticManager.SLOT_SMASH);
        if (item == null || item.getType().isAir()) return;
        var meta = item.getItemMeta();
        if (meta == null) return;
        meta.setEnchantmentGlintOverride(showArmed ? true : null);
        meta.displayName(showArmed
                ? GameConfigManager.getMessage("ability.monster-grab.armed-item-name", Map.of("name", getName()))
                : Component.text(getName()));
        item.setItemMeta(meta);
    }

    @Override
    public void onDeath(Hero hero) {
        // Will's Comment 4 decision: dying while Snatch is armed burns the full cooldown (handled
        // automatically by BaseAbility.onDeath when cooldown_starts: RESOLVE is awaiting resolve).
        disarm(hero);
        release(hero);
        clearThrown();
        StatusEffects.removeAllFrom(this); // a daze from a wall slam outlives the grab
        super.onDeath(hero);
    }

    @Override
    public void onOwnerLost(Hero hero) {
        disarm(hero);
        release(hero);
        clearThrown();
        StatusEffects.removeAllFrom(this);
        super.onOwnerLost(hero);
    }
}
