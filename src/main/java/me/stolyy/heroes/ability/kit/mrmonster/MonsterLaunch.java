package me.stolyy.heroes.ability.kit.mrmonster;

import me.stolyy.heroes.ability.AbilityType;
import me.stolyy.heroes.ability.template.CompositeAbility;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.mechanics.StatusEffects;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import me.stolyy.heroes.vfx.effect.VisualEffect;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Entity;
import org.bukkit.util.Vector;


/**
 * Mr. Monster's launch ({@code type: monsterlaunch}): throws him along his aim and ends in a {@link HandSlam} that
 * stops him dead, {@code hand_slam.after_ticks} after the launch. Landing, being knocked away or stunned before then
 * means no slam. A Rampage calls it off even while his hands are already up, and so does a clap before that. From the
 * press until the slam is over he takes {@code knockback_taken_mult} times the knockback. Landing within
 * {@code echo_window_ticks} sets off his {@link SeismicEcho} there.
 */
public class MonsterLaunch extends CompositeAbility {
    private final double aimStrength;
    private final double upBoost;
    private final boolean blockDuringPrimary;
    private final double knockbackTakenMult;
    private final int echoWindowTicks;

    private final int handSlamAfterTicks;
    private final HandSlam handSlam;

    private final SoundEffect launchSound;
    private final VisualEffect launchVisual;

    /** From the launch until he lands or dies. */
    private boolean flying;
    /** A Rampage or clap took over the flight. */
    private boolean takenOver;
    /** The hand slam has happened, or something stopped it from happening. */
    private boolean slamDone;
    private boolean leftGround;
    private int flightTicks;

    public MonsterLaunch(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.aimStrength = Configs.requireDouble(this.config, "aim_strength");
        this.upBoost = Configs.requireDouble(this.config, "up_boost");
        this.blockDuringPrimary = Configs.requireBoolean(this.config, "block_during_primary");
        this.knockbackTakenMult = Configs.requireDouble(this.config, "knockback_taken_mult");
        this.echoWindowTicks = Configs.requireInt(this.config, "echo_window_ticks");

        ConfigurationSection slam = Configs.requireSection(this.config, "hand_slam");
        this.handSlamAfterTicks = Configs.requireInt(slam, "after_ticks");
        this.handSlam = addChild(new HandSlam(slam, skin, getType()));

        this.launchSound = new SoundEffect(Configs.requireSection(this.config, "visuals.launch_sound"));
        this.launchVisual = new VisualEffect(Configs.requireSection(this.config, "visuals.launch_visual"));
    }

    @Override
    protected boolean canUse(Hero hero) {
        if (blockDuringPrimary && MonsterKit.isLeaping(hero)) return false;
        if (MonsterKit.isStriking(hero)) return false;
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
        Vector heading = aim.getDirection();
        flying = true;
        takenOver = false;
        slamDone = false;
        leftGround = !controller.isOnGround();
        flightTicks = 0;
        hero.getAttributes().addKnockbackTakenMultiplier(this, knockbackTakenMult);

        controller.setVelocity(heading.clone().multiply(aimStrength).add(new Vector(0, upBoost, 0)));
        launchSound.play(controller.getLocation(), controller);
        launchVisual.play(controller.getLocation(), heading);
    }

    @Override
    protected void onCompositeTick(Hero hero) {
        if (!flying) return;
        flightTicks++;
        boolean grounded = hero.getController().isOnGround();
        if (!grounded) leftGround = true;
        // Past the window, a launch that never got off the ground is over too.
        if (grounded && (leftGround || flightTicks > echoWindowTicks)) {
            land(hero);
            return;
        }
        if (takenOver) return;
        if (slamDone && !handSlam.isBusy()) dropArmor(hero);
        if (!slamDone && flightTicks >= handSlamAfterTicks) slamHands(hero);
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

    /** A Rampage or clap starts: it replaces the rest of the flight, with the hand slam and the hold that comes with it. */
    void takeOver(Hero hero) {
        takenOver = true;
        dropArmor(hero);
        handSlam.callOff();
    }

    private void land(Hero hero) {
        flying = false;
        dropArmor(hero);
        if (takenOver || !leftGround || flightTicks > echoWindowTicks) return;
        MonsterKit.plantEcho(hero, hero.getController().getLocation());
    }

    private void slamHands(Hero hero) {
        slamDone = true;
        if (hero.status().blocks(StatusEffects.Restriction.ABILITIES)
                || hero.status().blocks(StatusEffects.Restriction.MOVE)) return;
        hero.getController().setVelocity(new Vector(0, 0, 0));
        handSlam.execute(hero);
    }

    private void dropArmor(Hero hero) {
        hero.getAttributes().removeKnockbackTakenModifier(this);
    }

    @Override
    protected void onCompositeDeath(Hero hero) {
        flying = false;
        dropArmor(hero);
    }

    @Override
    protected void onCompositeOwnerLost(Hero hero) {
        flying = false;
        dropArmor(hero);
    }
}
