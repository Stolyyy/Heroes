package me.stolyy.heroes.ability.kit.mrmonster;

import me.stolyy.heroes.ability.template.Projectile;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.mechanics.StatusEffects;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Entity;
import org.bukkit.util.Vector;

/**
 * Boom clap ({@code type: monsterclap}): a {@link Projectile} fired by a pair of {@link MonsterHands} that spread
 * wide and then clap together. {@code clap_ticks} after the press the hands meet, and that same tick fires the shot
 * along his aim at that moment. One counter moves the hands and fires the shot, so the two cannot drift apart.
 * Pressed in midair it stops him dead and holds him there until the shot leaves, or until he is knocked away or
 * double jumps. When the shot leaves he gets {@code momentum_kept} of the momentum he had back. Pressed during a {@link MonsterLaunch}, it takes over from the hand slam at the end of it.
 */
public class MonsterClap extends Projectile {
    /** Each pose is shown a tick after it is set, so the counter sets the pose of the tick after it. */
    private static final int HAND_SMOOTH_TICKS = 1;
    /** Part of the clap spent spreading the hands; the rest brings them together. */
    private static final double SPREAD_SHARE = 0.5;
    private static final int LINGER_TICKS = 3;
    private static final double CHEST_BELOW_EYE = 0.55;

    private final boolean blockDuringPrimary;
    private final int clapTicks;
    private final double momentumKept;
    private final SoundEffect raiseSound;

    private final MonsterHands hands = new MonsterHands(HAND_SMOOTH_TICKS);
    /** Ticks since the press, or -1 with no clap going on. */
    private int elapsed = -1;
    private boolean stalling;
    private Vector momentum = new Vector();

    public MonsterClap(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.blockDuringPrimary = Configs.requireBoolean(this.config, "block_during_primary");
        this.clapTicks = Configs.requireInt(this.config, "clap_ticks");
        this.momentumKept = Configs.requireDouble(this.config, "momentum_kept");
        this.raiseSound = new SoundEffect(Configs.requireSection(this.config, "visuals.raise_sound"));
        if (clapTicks < 2) {
            throw new IllegalStateException("MonsterClap requires clap_ticks >= 2 to open and close the hands, got " + clapTicks);
        }
    }

    @Override
    protected boolean canUse(Hero hero) {
        if (blockDuringPrimary && MonsterKit.isLeaping(hero)) return false;
        return !MonsterKit.isClapping(hero) && super.canUse(hero);
    }

    /** From the press until the hands meet. */
    @Override
    public boolean isWindingUp() {
        return super.isWindingUp() || (elapsed >= 0 && elapsed < clapTicks);
    }

    /** Out of a Rampage it replaces the slam, unless he is already on his way down: then Faultline follows the slam. */
    @Override
    public void perform(Hero hero) {
        if (MonsterKit.waitForSlam(hero)) return;
        MonsterKit.cancelLeap(hero);
        startClap(hero);
    }

    /** Starts the clap; {@link #onProjectileTick} fires the shot. */
    void startClap(Hero hero) {
        elapsed = 0;
        MonsterKit.takeOverLaunch(hero);
        stalling = !hero.getController().isOnGround();
        momentum = hero.getMeasuredVelocity();
        stall(hero);
        raiseSound.play(hero.getController().getLocation(), hero.getController());
        Pose pose = Pose.at(0);
        hands.spawn(hero, middle(hero, pose), offset(hero, pose));
    }

    @Override
    protected void onProjectileTick(Hero hero) {
        if (elapsed < 0) return;
        elapsed++;
        if (elapsed > clapTicks + LINGER_TICKS) {
            endClap();
            return;
        }
        Pose pose = Pose.at(Math.min(1.0, (elapsed + HAND_SMOOTH_TICKS) / (double) clapTicks));
        hands.place(middle(hero, pose), offset(hero, pose), hero.getController().getEyeLocation().getDirection());
        if (elapsed == clapTicks) {
            if (stalling && !hero.status().blocks(StatusEffects.Restriction.MOVE)) {
                hero.getController().setVelocity(momentum.clone().multiply(momentumKept));
            }
            stalling = false;
            super.perform(hero);
        }
        stall(hero);
    }

    /** Written every tick: the server does not see a player's own momentum, so one write would not hold him. */
    private void stall(Hero hero) {
        if (!stalling || hero.status().blocks(StatusEffects.Restriction.MOVE)) return;
        hero.getController().setVelocity(new Vector(0, 0, 0));
    }

    @Override
    public void onKnockbackTaken(Hero hero, Entity source, Vector knockback) {
        super.onKnockbackTaken(hero, source, knockback);
        if (knockback.lengthSquared() > 0) stalling = false;
    }

    @Override
    public void onDoubleJump(Hero hero) {
        super.onDoubleJump(hero);
        stalling = false;
    }

    private static Location middle(Hero hero, Pose pose) {
        Location eye = hero.getController().getEyeLocation();
        return eye.add(eye.getDirection().multiply(pose.forward())).subtract(0, CHEST_BELOW_EYE, 0);
    }

    private static Vector offset(Hero hero, Pose pose) {
        return MonsterHands.rightOf(MonsterHands.horizontalAim(hero)).multiply(pose.spread());
    }

    private void endClap() {
        elapsed = -1;
        stalling = false;
        hands.clear();
    }

    @Override
    public void onDeath(Hero hero) {
        super.onDeath(hero);
        endClap();
    }

    @Override
    public void onOwnerLost(Hero hero) {
        super.onOwnerLost(hero);
        endClap();
    }

    /** How far in front of him the hands are, and how far each is from the middle. */
    private record Pose(double forward, double spread) {
        private static final Pose START = new Pose(0.45, 0.55);
        private static final Pose OPEN = new Pose(0.25, 1.05);
        private static final Pose TOGETHER = new Pose(0.90, 0.12);

        /** The pose {@code progress} of the way through the clap: out to the sides, then together, gaining speed. */
        static Pose at(double progress) {
            if (progress <= SPREAD_SHARE) return between(START, OPEN, progress / SPREAD_SHARE);
            double closing = (progress - SPREAD_SHARE) / (1.0 - SPREAD_SHARE);
            return between(OPEN, TOGETHER, closing * closing);
        }

        private static Pose between(Pose from, Pose to, double t) {
            return new Pose(from.forward + (to.forward - from.forward) * t, from.spread + (to.spread - from.spread) * t);
        }
    }
}
