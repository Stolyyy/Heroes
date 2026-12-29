package me.stolyy.heroes.ability.kit.mrmonster;

import me.stolyy.heroes.ability.AbilityType;
import me.stolyy.heroes.ability.template.CompositeAbility;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.mechanics.StatusEffects;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import me.stolyy.heroes.vfx.effect.VisualEffect;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.Vector;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Mr. Monster's launch ({@code type: monsterlaunch}), for the test variants: throws him along his aim. Landing within
 * {@code echo_window_ticks} sets off his {@link SeismicEcho} there. It has no hit of its own unless {@code hitbox.enabled},
 * and keeps its momentum unless {@code hand_slam.enabled} ends it in a {@link HandSlam} that stops him dead,
 * {@code hand_slam.after_ticks} after the launch. Landing, being knocked away or stunned, or a dive before
 * then means no slam. A Rampage calls it off even while his hands are already up. Works as a form of Faultline or as a passive on a key.
 */
public class MonsterLaunch extends CompositeAbility {
    private final double aimStrength;
    private final double upBoost;
    private final boolean blockDuringPrimary;
    private final boolean oncePerAirtime;
    private final int echoWindowTicks;

    private final boolean hitboxEnabled;
    private final double hitboxRadius;
    private final double hitboxDamage;
    private final double hitboxKnockback;

    private final boolean handSlamEnabled;
    private final int handSlamAfterTicks;
    private final HandSlam handSlam;

    private final SoundEffect launchSound;
    private final SoundEffect hitSound;
    private final VisualEffect launchVisual;

    /** From the launch until he lands or dies. */
    private boolean flying;
    /** A Rampage or dive took over the flight; it lands with an echo of its own. */
    private boolean takenOver;
    /** The hand slam has happened, or something stopped it from happening. */
    private boolean slamDone;
    private boolean leftGround;
    private int flightTicks;
    private Vector heading;
    private Location sweepFrom;
    private final Map<UUID, Long> hitHistory = new HashMap<>();

    public MonsterLaunch(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.aimStrength = Configs.requireDouble(this.config, "aim_strength");
        this.upBoost = Configs.requireDouble(this.config, "up_boost");
        this.blockDuringPrimary = Configs.requireBoolean(this.config, "block_during_primary");
        this.oncePerAirtime = Configs.requireBoolean(this.config, "once_per_airtime");
        this.echoWindowTicks = Configs.requireInt(this.config, "echo_window_ticks");

        ConfigurationSection hitbox = Configs.requireSection(this.config, "hitbox");
        this.hitboxEnabled = Configs.requireBoolean(hitbox, "enabled");
        this.hitboxRadius = Configs.requireDouble(hitbox, "radius");
        this.hitboxDamage = Configs.requireDouble(hitbox, "damage");
        this.hitboxKnockback = Configs.requireDouble(hitbox, "knockback");

        ConfigurationSection slam = Configs.requireSection(this.config, "hand_slam");
        this.handSlamEnabled = Configs.requireBoolean(slam, "enabled");
        this.handSlamAfterTicks = Configs.requireInt(slam, "after_ticks");
        this.handSlam = addChild(new HandSlam(slam, skin, getType()));

        this.launchSound = new SoundEffect(Configs.requireSection(this.config, "visuals.launch_sound"));
        this.hitSound = new SoundEffect(Configs.requireSection(this.config, "visuals.hit_sound"));
        this.launchVisual = new VisualEffect(Configs.requireSection(this.config, "visuals.launch_visual"));
    }

    @Override
    protected boolean canUse(Hero hero) {
        if (blockDuringPrimary && MonsterKit.isLeaping(hero)) return false;
        if (MonsterKit.isStriking(hero)) return false;
        if (oncePerAirtime && flying) return false;
        // A held Q keeps sending drops, and would spend a second launch as soon as the cooldown allowed it.
        if (getType() == AbilityType.PASSIVE_DROP && hero.isDropHeld()) return false;
        return super.canUse(hero);
    }

    @Override
    public void perform(Hero hero) {
        Controller controller = hero.getController();
        Location aim = controller.getLocation();
        // From the ground, an aim at the floor would only push him into it.
        if (controller.isOnGround()) aim.setPitch(Math.min(0, aim.getPitch()));
        heading = aim.getDirection();
        flying = true;
        takenOver = false;
        slamDone = !handSlamEnabled;
        leftGround = !controller.isOnGround();
        flightTicks = 0;
        hitHistory.clear();
        sweepFrom = controller.getCenter();

        controller.setVelocity(heading.clone().multiply(aimStrength).add(new Vector(0, upBoost, 0)));
        launchSound.play(controller.getLocation(), controller);
        launchVisual.play(controller.getLocation(), heading);
    }

    @Override
    protected void onCompositeTick(Hero hero) {
        if (!flying) return;
        if (MonsterKit.isLeaping(hero) || MonsterKit.isDunking(hero)) takenOver = true;
        flightTicks++;
        boolean grounded = hero.getController().isOnGround();
        if (!grounded) leftGround = true;
        // Past the window, a launch that never got off the ground is over too.
        if (grounded && (leftGround || flightTicks > echoWindowTicks)) {
            land(hero);
            return;
        }
        if (takenOver) return;
        if (hitboxEnabled && flightTicks <= echoWindowTicks) hitAlongPath(hero);
        if (flying && !slamDone && flightTicks >= handSlamAfterTicks) slamHands(hero);
    }

    @Override
    public void onLand(Hero hero) {
        super.onLand(hero);
        if (flying && leftGround) land(hero);
    }

    @Override
    public void onKnockbackTaken(Hero hero, Entity source, Vector knockback) {
        super.onKnockbackTaken(hero, source, knockback);
        // Stopping him now would take away the knockback instead of the launch.
        if (knockback.lengthSquared() > 0) slamDone = true;
    }

    /** A Rampage starts: it replaces the rest of the flight, with the hand slam and the stall that holds him still. */
    void takeOver() {
        takenOver = true;
        handSlam.callOff();
    }

    private void land(Hero hero) {
        flying = false;
        if (takenOver || !leftGround || flightTicks > echoWindowTicks) return;
        MonsterKit.plantEcho(hero, hero.getController().getLocation());
    }

    private void hitAlongPath(Hero hero) {
        LivingEntity self = hero.getController().getEntity();
        Location center = hero.getController().getCenter();
        Hitbox path = Hitbox.sweptSphere(sweepFrom, center, hitboxRadius);
        sweepFrom = center;
        path.exclude(self)
                .excludeTeammates(self)
                .filter(victim -> PracticeManager.isWithinPracticeBounds(hero, victim.getLocation()))
                .attackDamage(hitboxDamage)
                .shareHitHistory(hitHistory)
                .onHit(victim -> {
                    hitSound.play(victim.getEyeLocation(), hero.getController());
                    hit(hero, victim)
                            .damage(hitboxDamage)
                            .knockback(hitboxKnockback)
                            .direction(heading)
                            .execute();
                })
                .check();
    }

    private void slamHands(Hero hero) {
        // A clap he started on the way finishes first.
        if (MonsterKit.isStriking(hero)) return;
        slamDone = true;
        if (hero.status().blocks(StatusEffects.Restriction.ABILITIES)
                || hero.status().blocks(StatusEffects.Restriction.MOVE)) return;
        hero.getController().setVelocity(new Vector(0, 0, 0));
        handSlam.execute(hero);
    }

    @Override
    protected void onCompositeDeath(Hero hero) {
        flying = false;
    }

    @Override
    protected void onCompositeOwnerLost(Hero hero) {
        flying = false;
    }
}
