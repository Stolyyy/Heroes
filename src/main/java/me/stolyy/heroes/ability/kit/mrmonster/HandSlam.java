package me.stolyy.heroes.ability.kit.mrmonster;

import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.ability.AbilityType;
import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.mechanics.StatusEffects;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.physics.WallDetection;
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
 * Mr. Monster's midair hand slam: raises two animated skin-matched hands overhead during the windup, then slams
 * them down in front of him while a brief stall holds him in the air, so both players can read the strike zone
 * and its timing. It is part of {@link MonsterLaunch} and stops him dead. Slammed in midair, he then drops for
 * {@code dive_ticks} at {@code dive_speed} with the slam still hitting anyone new it reaches. Landing, being knocked
 * away or a double jump ends the stall and the drop.
 */
public class HandSlam extends BaseAbility {
    private static final double HAND_SIDE_SPREAD = 0.55;
    private static final int HAND_SMOOTH_TICKS = 2;
    private static final int SLAM_SWING_TICKS = 3;
    private static final int SLAM_LINGER_TICKS = 4;

    private final double forwardOffset;
    private final double verticalOffset;
    private final double kbAngle;
    private final double groundKbAngle;
    private final int stallTicks;
    private final double stallMinY;
    private final int diveTicks;
    private final double diveSpeed;

    private final SoundEffect dunkSound;
    private final SoundEffect hitSound;
    private final VisualEffect dunkVisual;
    private final VisualEffect telegraphVisual;

    private int stallTicksLeft = 0;
    private int diveTicksLeft = 0;
    private final Map<UUID, Long> struck = new HashMap<>();
    private int windupTotalTicks = 1;
    private int windupElapsedTicks = 0;
    private int slamElapsedTicks = -1;
    private final MonsterHands hands = new MonsterHands(HAND_SMOOTH_TICKS);

    /** For an ability of type {@code ownerType} that ends in a hand slam. */
    HandSlam(ConfigurationSection config, HeroSkin skin, AbilityType ownerType) {
        super(config, skin, ownerType);
        this.forwardOffset = Configs.requireDouble(this.config, "forward_offset");
        this.verticalOffset = Configs.requireDouble(this.config, "vertical_offset");
        this.kbAngle = Configs.requireDouble(this.config, "kb_angle");
        this.groundKbAngle = Configs.requireDouble(this.config, "ground_kb_angle");
        this.stallTicks = Configs.requireInt(this.config, "stall_ticks");
        this.stallMinY = Configs.requireDouble(this.config, "stall_min_y");
        this.diveTicks = Configs.requireInt(this.config, "dive_ticks");
        this.diveSpeed = Configs.requireDouble(this.config, "dive_speed");
        this.dunkSound = new SoundEffect(Configs.requireSection(this.config, "visuals.dunk_sound"));
        this.hitSound = new SoundEffect(Configs.requireSection(this.config, "visuals.hit_sound"));
        this.dunkVisual = new VisualEffect(Configs.requireSection(this.config, "visuals.dunk_visual"));
        this.telegraphVisual = new VisualEffect(Configs.requireSection(this.config, "visuals.telegraph_visual"));
    }

    @Override
    protected void onCast(Hero hero) {
        stallTicksLeft = stallTicks;
    }

    @Override
    protected void onWindupStart(Hero hero) {
        super.onWindupStart(hero);
        windupTotalTicks = Math.max(1, (int) Math.round(windupMs / (double) Heroes.MS_PER_TICK));
        windupElapsedTicks = 0;
        slamElapsedTicks = -1;
        spawnHands(hero);
        drawTelegraph(hero);
    }

    @Override
    protected void onTick(Hero hero) {
        if (isWindingUp()) {
            windupElapsedTicks++;
            double progress = Math.min(1.0, windupElapsedTicks / (double) windupTotalTicks);
            updateHandsOverhead(hero, progress);
            drawTelegraph(hero);
        } else if (slamElapsedTicks >= 0) {
            slamElapsedTicks++;
            int totalSlam = SLAM_SWING_TICKS + SLAM_LINGER_TICKS;
            if (slamElapsedTicks > totalSlam) {
                clearHands();
            } else if (hero.getController() != null) {
                double swingT = Math.min(1.0, slamElapsedTicks / (double) SLAM_SWING_TICKS);
                updateHandsSlamArc(hero, swingT);
            }
        }

        if (diveTicksLeft > 0) {
            tickDive(hero);
        } else if (stallTicksLeft > 0) {
            stallTicksLeft--;
            hold(hero);
        }
    }

    /** Written every tick: the server does not see a player's own momentum, so it cannot tell when it is gone. */
    private void hold(Hero hero) {
        hero.getController().setVelocity(new Vector(0, stallMinY, 0));
    }

    private void tickDive(Hero hero) {
        // Stunned, held or grabbed: writing his velocity would pull him out of it.
        if (hero.getController().isOnGround() || hero.status().blocks(StatusEffects.Restriction.MOVE)) {
            letGo();
            return;
        }
        strike(hero);
        // The strike can win the match, which ends the drop.
        if (diveTicksLeft <= 0) return;
        if (--diveTicksLeft == 0) hold(hero);
        else hero.getController().setVelocity(new Vector(0, -diveSpeed, 0));
    }

    /** From raising his hands until the stall or drop after the slam is over. */
    boolean isBusy() {
        return isWindingUp() || stallTicksLeft > 0 || diveTicksLeft > 0;
    }

    /** Drops a slam that has not struck yet, and lets go of him if it has. */
    final void callOff() {
        if (isWindingUp()) {
            cancelWindup();
            clearHands();
        }
        letGo();
    }

    /** Ends the stall and the drop. */
    private void letGo() {
        stallTicksLeft = 0;
        diveTicksLeft = 0;
    }

    @Override
    public void onKnockbackTaken(Hero hero, Entity source, Vector knockback) {
        super.onKnockbackTaken(hero, source, knockback);
        if (knockback.lengthSquared() > 0) letGo();
    }

    @Override
    public void onDoubleJump(Hero hero) {
        super.onDoubleJump(hero);
        letGo();
    }

    /** Slams the hands down where he is, and starts the drop if he is in the air. */
    @Override
    public void perform(Hero hero) {
        swingHands(hero, impactCenter(hero, MonsterHands.horizontalAim(hero)));
        struck.clear();
        if (!hero.getController().isOnGround()) {
            stallTicksLeft = 0;
            diveTicksLeft = diveTicks;
            hero.getController().setVelocity(new Vector(0, -diveSpeed, 0));
        }
        strike(hero);
    }

    /** Hits everyone in front of him, each at most once per slam. */
    private void strike(Hero hero) {
        LivingEntity self = hero.getController().getEntity();
        Vector horizontal = MonsterHands.horizontalAim(hero);
        Location impactCenter = impactCenter(hero, horizontal);
        if (!PracticeManager.isWithinPracticeBounds(hero, impactCenter)) return;

        Hitbox.sphere(impactCenter, radius)
                .exclude(self)
                .excludeTeammates(self)
                .filter(victim -> PracticeManager.isWithinPracticeBounds(hero, victim.getLocation()))
                .shareHitHistory(struck)
                .onHit(victim -> {
                    hitSound.play(victim.getEyeLocation(), hero.getController());
                    double angle = WallDetection.isGrounded(victim) ? groundKbAngle : kbAngle;
                    hit(hero, victim)
                            .damage(damage)
                            .knockback(knockback)
                            .direction(horizontal)
                            .pitch(angle)
                            .execute();
                })
                .check();
    }

    /** Starts the downswing of the hands, with the slam's sound and visual at {@code impact}. */
    private void swingHands(Hero hero, Location impact) {
        slamElapsedTicks = 0;
        updateHandsSlamArc(hero, 0.33);
        dunkSound.play(impact, hero.getController());
        dunkVisual.play(impact, MonsterHands.horizontalAim(hero), hero.getSkin().getId());
    }

    /** Shows the slam's hit sphere where it would land now, so it follows his aim through the windup. */
    private void drawTelegraph(Hero hero) {
        Vector horizontal = MonsterHands.horizontalAim(hero);
        Location center = impactCenter(hero, horizontal);
        if (!PracticeManager.isWithinPracticeBounds(hero, center)) return;
        telegraphVisual.play(center, horizontal, radius, hero.getSkin().getId());
    }

    private Location impactCenter(Hero hero, Vector horizontal) {
        return hero.getController().getEyeLocation()
                .add(horizontal.clone().multiply(forwardOffset))
                .add(0, verticalOffset, 0);
    }

    private void spawnHands(Hero hero) {
        Vector side = MonsterHands.rightOf(MonsterHands.horizontalAim(hero)).multiply(HAND_SIDE_SPREAD);
        hands.spawn(hero, hero.getController().getEyeLocation().add(0, 0.7, 0), side);
    }

    /** Holds the hands above his head, {@code progress} of the way up to the top of the raise. */
    private void updateHandsOverhead(Hero hero, double progress) {
        double y = 1.9 + 0.55 * progress; // rises overhead to ~2.45 above feet
        double fwd = 0.25 + 0.30 * progress;
        double spread = HAND_SIDE_SPREAD * (1.0 - 0.35 * progress);
        Vector dir = MonsterHands.horizontalAim(hero).multiply(0.35).add(new Vector(0, 1.0, 0)).normalize();
        placeHands(hero, fwd, spread, y, dir);
    }

    /** Pulls both hands smoothly from overhead (~2.45) down to knee level (~0.45) in front of Mr. Monster. */
    private void updateHandsSlamArc(Hero hero, double swingT) {
        double y = 2.45 - 2.00 * swingT;       // overhead (2.45) -> knees (0.45)
        double fwd = 0.55 + 0.45 * Math.sin(swingT * Math.PI * 0.75); // sweeps slightly out then down to knees
        Vector dir = MonsterHands.horizontalAim(hero).multiply(0.45).add(new Vector(0, 1.0 - 2.0 * swingT, 0)).normalize();
        placeHands(hero, fwd, 0.36, y, dir);
    }

    private void placeHands(Hero hero, double forward, double spread, double y, Vector direction) {
        Vector horizontal = MonsterHands.horizontalAim(hero);
        Location middle = hero.getController().getLocation().add(horizontal.clone().multiply(forward)).add(0, y, 0);
        hands.place(middle, MonsterHands.rightOf(horizontal).multiply(spread), direction);
    }

    private void clearHands() {
        hands.clear();
        slamElapsedTicks = -1;
    }

    @Override
    public void onDeath(Hero hero) {
        super.onDeath(hero);
        letGo();
        clearHands();
    }

    @Override
    public void onOwnerLost(Hero hero) {
        super.onOwnerLost(hero);
        letGo();
        clearHands();
    }
}
