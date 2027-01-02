package me.stolyy.heroes.ability.kit.gravyjones;

import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.ability.template.CompositeAbility;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.mechanics.StatusEffects;
import me.stolyy.heroes.physics.WallDetection;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.util.GameConfigManager;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import me.stolyy.heroes.vfx.effect.VisualEffect;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Entity;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;
import java.util.Map;

/**
 * Deck Cannon ({@code activation: SNEAK}, {@code cooldown_starts: RESOLVE}). Jones builds a cannon in
 * front of him ({@code assemble_ticks}) and mans it for up to {@code mounted_duration} seconds, or
 * {@code air_mounted_duration} when he started it in the air, held in place but free to aim. His next primary press fires {@code shot:}, his next secondary press shoots him out along his
 * aim ({@code launch:}); either uses the cannon up. Sneaking again, running out of time, a hard hit, or any other
 * status that stops him moving or using abilities ends it unused, at the shorter {@code miss_cooldown}. If he
 * fires or gets off in midair with no double jump left, he gets one back.
 *
 * <p>What holds him are two statuses of his own ({@code assemble_status}, then {@code mounted_status}). They are the
 * only record of it: whatever ends them ends the cannon.
 */
public class DeckCannon extends CompositeAbility {
    private enum Stage { NONE, ASSEMBLING, MOUNTED }

    private final CannonShot shot;
    private final int assembleTicks;
    private final int hammerIntervalTicks;
    private final int groundMountedTicks;
    private final int airMountedTicks;
    private final int aimIntervalTicks;
    private final int postShotLockoutTicks;
    private final double launchSpeed;
    private final double launchMinY;
    private final int launchTrailTicks;
    private final StatusEffects.Spec assembleStatus;
    private final StatusEffects.Spec mountedStatus;
    private final ConfigurationSection modelConfig;
    private final SoundEffect hammerSound, readySound, launchSound, breakSound;
    private final VisualEffect assembleVisual, aimVisual, launchVisual, launchTrailVisual, breakVisual;

    private Stage stage = Stage.NONE;
    private int stageTicks;
    private int mountedTicks;
    private boolean triggerArmed;
    private @Nullable DeckCannonModel model;
    private int trailTicksLeft;

    public DeckCannon(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        if (!deferCooldown) {
            throw new IllegalStateException("DeckCannon needs cooldown_starts: RESOLVE (its cooldown starts when he leaves the cannon)");
        }
        this.shot = addChild(new CannonShot(Configs.requireSection(this.config, "shot"), skin, type));
        this.assembleTicks = requirePositiveInt("assemble_ticks");
        this.hammerIntervalTicks = requirePositiveInt("visuals.hammer_interval_ticks");
        this.groundMountedTicks = (int) Math.round(Configs.requireDouble(this.config, "mounted_duration") * Heroes.TICKS_PER_SECOND);
        this.airMountedTicks = (int) Math.round(Configs.requireDouble(this.config, "air_mounted_duration") * Heroes.TICKS_PER_SECOND);
        this.aimIntervalTicks = requirePositiveInt("visuals.aim_interval_ticks");
        this.postShotLockoutTicks = Configs.requireInt(this.config, "post_shot_lockout_ticks");
        this.launchSpeed = Configs.requireDouble(this.config, "launch.speed");
        this.launchMinY = Configs.requireDouble(this.config, "launch.min_y");
        this.launchTrailTicks = Configs.requireInt(this.config, "visuals.launch_trail_ticks");
        this.assembleStatus = StatusEffects.Spec.fromConfigIndefinite(this.config, "assemble_status");
        this.mountedStatus = StatusEffects.Spec.fromConfigIndefinite(this.config, "mounted_status");
        this.modelConfig = Configs.requireSection(this.config, "visuals.model");
        this.hammerSound = SoundEffect.optional(this.config, "visuals.hammer_sound");
        this.readySound = SoundEffect.optional(this.config, "visuals.ready_sound");
        this.launchSound = SoundEffect.optional(this.config, "visuals.launch_sound");
        this.breakSound = SoundEffect.optional(this.config, "visuals.break_sound");
        this.assembleVisual = VisualEffect.optional(this.config, "visuals.assemble_visual");
        this.aimVisual = VisualEffect.optional(this.config, "visuals.aim_visual");
        this.launchVisual = VisualEffect.optional(this.config, "visuals.launch_visual");
        this.launchTrailVisual = VisualEffect.optional(this.config, "visuals.launch_trail_visual");
        this.breakVisual = VisualEffect.optional(this.config, "visuals.break_visual");
    }

    private int requirePositiveInt(String key) {
        int value = Configs.requireInt(this.config, key);
        if (value <= 0) throw new IllegalStateException("DeckCannon " + key + " must be > 0, got " + value);
        return value;
    }

    /** True while {@code hero} is building or manning a deck cannon. */
    static boolean isManning(Hero hero) {
        return hero.findAbility(DeckCannon.class).map(cannon -> cannon.stage != Stage.NONE).orElse(false);
    }

    @Override
    public boolean isDeployed(Hero hero) {
        return stage != Stage.NONE;
    }

    @Override
    protected boolean canUse(Hero hero) {
        return stage == Stage.NONE && !hero.status().blocks(StatusEffects.Restriction.MOVE);
    }

    @Override
    public void perform(Hero hero) {
        Controller controller = hero.getController();
        stage = Stage.ASSEMBLING;
        stageTicks = 0;
        trailTicksLeft = 0;
        mountedTicks = WallDetection.isGrounded(controller.getEntity()) ? groundMountedTicks : airMountedTicks;
        model = new DeckCannonModel(modelConfig, hero, controller.getLocation());
        StatusEffects.applyTo(controller.getEntity(), assembleStatus, this, hero, null);
    }

    /** Sneaking again on the cannon gets off it. */
    @Override
    protected boolean canRecast(Hero hero) {
        return stage == Stage.MOUNTED;
    }

    @Override
    protected boolean tryRecast(Hero hero) {
        leaveUnused(hero);
        restoreJumpInAir(hero);
        return true;
    }

    @Override
    protected void onCompositeTick(Hero hero) {
        if (trailTicksLeft > 0) {
            trailTicksLeft--;
            launchTrailVisual.play(hero.getController().getCenter());
        }
        if (stage == Stage.NONE) return;
        if (!isHeldByCannonAlone(hero)) {
            leaveUnused(hero);
            return;
        }
        stageTicks++;
        if (stage == Stage.ASSEMBLING) tickAssembly(hero);
        else tickMounted(hero);
    }

    private void tickAssembly(Hero hero) {
        Controller controller = hero.getController();
        Location feet = controller.getLocation();
        model.pose(feet, controller.getEyeLocation(), Math.min(1.0, stageTicks / (double) assembleTicks));
        controller.showActionBarPrompt(GameConfigManager.getMessage("ability.gravyjones.cannon-assembling"));
        if (stageTicks % hammerIntervalTicks == 0) {
            hammerSound.play(feet, controller);
            assembleVisual.play(inFront(feet));
        }
        if (stageTicks >= assembleTicks) mount(hero);
    }

    private void mount(Hero hero) {
        Controller controller = hero.getController();
        stage = Stage.MOUNTED;
        stageTicks = 0;
        triggerArmed = false;
        StatusEffects.applyTo(controller.getEntity(), mountedStatus, this, hero, null);
        hero.setSecondaryOverride(() -> launch(hero));
        armTrigger(hero);
        readySound.play(controller.getLocation(), controller);
    }

    /** A fire button still held down from before he got on must not set the cannon off: it is armed once released. */
    private void armTrigger(Hero hero) {
        if (hero.getController().isUseHeld()) {
            hero.suppressPrimary(2);
            return;
        }
        triggerArmed = true;
        hero.setPrimaryOverride(() -> fire(hero));
    }

    private void tickMounted(Hero hero) {
        if (stageTicks >= mountedTicks) {
            fire(hero);
            return;
        }
        if (!triggerArmed) armTrigger(hero);

        Controller controller = hero.getController();
        model.pose(controller.getLocation(), controller.getEyeLocation(), 1.0);
        if (stageTicks % aimIntervalTicks == 0) {
            Location landing = shot.landingPoint(hero);
            if (landing != null) aimVisual.play(landing);
        }
        String seconds = String.format(Locale.ROOT, "%.1f", (mountedTicks - stageTicks) / (double) Heroes.TICKS_PER_SECOND);
        controller.showActionBarPrompt(GameConfigManager.getMessage("ability.gravyjones.cannon-mounted", Map.of("seconds", seconds)));
    }

    private void fire(Hero hero) {
        dismantle(hero);
        resolveCooldown(hero);
        hero.suppressPrimary(postShotLockoutTicks);
        shot.execute(hero);
        restoreJumpInAir(hero);
    }

    /** Getting off in midair without a launch leaves him a way back. Being knocked off or launched does not. */
    private static void restoreJumpInAir(Hero hero) {
        if (!WallDetection.isGrounded(hero.getController().getEntity())) hero.getMobility().restoreJumpIfSpent(hero);
    }

    private void launch(Hero hero) {
        dismantle(hero);
        resolveCooldown(hero);
        Controller controller = hero.getController();
        Vector aim = controller.getEyeLocation().getDirection();
        Vector velocity = aim.clone().multiply(launchSpeed);
        // Only the ground needs the help: in midair he can fire himself straight down.
        if (WallDetection.isGrounded(controller.getEntity())) velocity.setY(Math.max(velocity.getY(), launchMinY));
        controller.setVelocity(velocity);
        controller.setFallDistance(0f);
        trailTicksLeft = launchTrailTicks;
        launchSound.play(controller.getLocation(), controller);
        launchVisual.play(controller.getCenter(), aim);
    }

    private void leaveUnused(Hero hero) {
        dismantle(hero);
        resolveMissCooldown();
    }

    /** False once his own hold has been ended, or something else stops him moving or using abilities. */
    private boolean isHeldByCannonAlone(Hero hero) {
        boolean held = false;
        for (StatusEffects.ActiveEffect effect : hero.status().active()) {
            StatusEffects.Spec spec = effect.spec();
            if (effect.source() == this) held = true;
            else if (spec.blockMove() || spec.blockAbilities() || spec.hold()) return false;
        }
        return held;
    }

    /** Takes the cannon down and lets him go, however it ended. Starts no cooldown. */
    private void dismantle(Hero hero) {
        if (stage == Stage.NONE) return;
        stage = Stage.NONE;
        StatusEffects.removeAllFrom(this);
        hero.clearPrimaryOverride();
        hero.clearSecondaryOverride();
        model.remove();
        model = null;
        Location at = inFront(hero.getController().getLocation());
        breakSound.play(at);
        breakVisual.play(at);
    }

    private static Location inFront(Location feet) {
        Vector ahead = feet.getDirection().setY(0);
        return ahead.isZero() ? feet.clone() : feet.clone().add(ahead.normalize().multiply(1.7)).add(0, 0.5, 0);
    }

    /** The hit that knocks him loose ends the hold before this runs, so he cannot still fire until the next tick. */
    @Override
    public void onKnockbackTaken(Hero hero, Entity source, Vector knockback) {
        super.onKnockbackTaken(hero, source, knockback);
        if (stage != Stage.NONE && !isHeldByCannonAlone(hero)) leaveUnused(hero);
    }

    @Override
    protected void onCompositeDeath(Hero hero) {
        trailTicksLeft = 0;
        dismantle(hero);
    }

    @Override
    protected void onCompositeOwnerLost(Hero hero) {
        dismantle(hero);
    }
}
