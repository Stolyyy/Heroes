package me.stolyy.heroes.ability.kit.mrmonster;

import me.stolyy.heroes.ability.template.LeapSlam;
import me.stolyy.heroes.game.PracticeArena;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.physics.Interactions;
import me.stolyy.heroes.physics.WallDetection;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.CraterEffect;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import me.stolyy.heroes.vfx.effect.VisualEffect;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Mr. Monster's primary ({@code type: monsterleap}, Rampage): one {@link LeapSlam} cycle. While he
 * rises, a sphere of {@code rise_hit.radius} travels with him and carries each enemy it touches
 * along his launch velocity. On descent, contacting an enemy in midair stops the descent
 * immediately, pops the slam AoE there, and gives Mr. Monster an upward bounce. Ground landings
 * pop the AoE with a crater visual and leave a {@link SeismicEcho} fracture. Victims hit by the
 * descent contact are never double-hit by the AoE, and the AoE drives victims toward the ground
 * at a fixed angle along the descent heading.
 *
 * <p>The slam only happens over real ground: with none along its path within {@code slam_ground_check},
 * or when he sneaks at any point of the rise, the leap simply ends where he is, with his momentum and
 * double jumps. A slam that has not landed after {@code jumps_return_ticks} gives the jumps back too.
 * Sneaking at the press performs an angular quick-pop leap that never slams and never locks his jumps; with
 * {@code sneak_first_dash} that leap is the normal launch instead of the quick pop.
 *
 * <p>With {@code second_click.enabled} the slam never starts by itself: a second press does it, from
 * {@code second_click.after_ticks} after the launch until he lands. His jumps then lock only during the slam.
 */
public class MonsterLeap extends LeapSlam {
    private final double riseRadius;
    private final double riseDamage;
    private final boolean sneakFirstDash;
    private final double sneakLaunchSpeed;
    private final double sneakLaunchVerticalBoost;
    private final double contactBounceY;
    private final double slamGroundCheck;
    private final int jumpsReturnTicks;
    private final boolean slamsOnSecondClick;
    private final int secondClickAfterTicks;

    private final double aoeRadius;
    private final double aoeDamage;
    private final double aoeKnockback;
    private final double aoeKbAngleDeg;
    private final boolean aoePiercesWalls;
    private final SoundEffect aoeSound;
    private final SoundEffect aoeHitSound;
    private final VisualEffect aoeImpactVisual;
    private final @Nullable CraterEffect aoeCrater;

    /**
     * Ticks in a row without a held primary button that count as letting go. A held button resends about every 4 ticks,
     * so a single late packet reads as one released tick.
     */
    private static final int RELEASE_TICKS = 2;

    private final Map<UUID, Long> riseHitHistory = new HashMap<>();
    private Vector carryVelocity = new Vector();
    private boolean launchOnly = false;
    private boolean leftGround = false;
    private int ticksReleased = 0;

    public MonsterLeap(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.riseRadius = Configs.requireDouble(this.config, "rise_hit.radius");
        this.riseDamage = Configs.requireDouble(this.config, "rise_hit.damage");
        this.sneakFirstDash = this.config.getBoolean("sneak_first_dash", false);
        this.sneakLaunchSpeed = sneakFirstDash ? 0 : Configs.requireDouble(this.config, "sneak_launch_speed");
        this.sneakLaunchVerticalBoost = sneakFirstDash
                ? 0 : Configs.requireDouble(this.config, "sneak_launch_vertical_boost");
        this.contactBounceY = Configs.requireDouble(this.config, "contact_bounce_y");
        this.slamGroundCheck = Configs.requireDouble(this.config, "slam_ground_check");
        this.jumpsReturnTicks = Configs.requireInt(this.config, "jumps_return_ticks");
        this.slamsOnSecondClick = this.config.getBoolean("second_click.enabled", false);
        this.secondClickAfterTicks = slamsOnSecondClick
                ? Configs.requireInt(this.config, "second_click.after_ticks") : 0;

        ConfigurationSection aoeSec = Configs.requireSection(this.config, "aoe");
        this.aoeRadius = Configs.requireDouble(aoeSec, "radius");
        this.aoeDamage = Configs.requireDouble(aoeSec, "damage");
        this.aoeKnockback = Configs.requireDouble(aoeSec, "knockback");
        this.aoeKbAngleDeg = Configs.requireDouble(aoeSec, "kb_angle_deg");
        this.aoePiercesWalls = Configs.requireBoolean(aoeSec, "pierces_walls");
        this.aoeSound = SoundEffect.optional(aoeSec, "visuals.activation_sound");
        this.aoeHitSound = SoundEffect.optional(aoeSec, "visuals.hit_sound");
        this.aoeImpactVisual = VisualEffect.optional(aoeSec, "visuals.impact_visual");
        this.aoeCrater = CraterEffect.optional(aoeSec, "visuals.crater");
    }

    @Override
    protected boolean usesCustomLanding() {
        return true;
    }

    @Override
    protected boolean canUse(Hero hero) {
        return !isActive() && !MonsterKit.isStriking(hero) && super.canUse(hero);
    }

    @Override
    protected boolean sweepsDescent() {
        return true;
    }

    /** Ends the leap where he is, with no slam. */
    void cancel(Hero hero) {
        finishLeapEarly(hero);
    }

    @Override
    protected void onLeapStart(Hero hero) {
        launchOnly = hero.getController().isSneaking();
        riseHitHistory.clear();
        leftGround = false;
        ticksReleased = 0;
        if (!launchOnly && !slamsOnSecondClick) hero.getMobility().blockJumps(hero, this);
    }

    @Override
    protected boolean descendsAutomatically() {
        return launchOnly || !slamsOnSecondClick;
    }

    @Override
    protected boolean canRecast(Hero hero) {
        return !descendsAutomatically() && isRising()
                && ticksSinceLaunch() >= secondClickAfterTicks
                && ticksReleased >= RELEASE_TICKS
                && slamReachesGround(hero);
    }

    @Override
    protected boolean tryRecast(Hero hero) {
        hero.getMobility().blockJumps(hero, this);
        startDescent(hero);
        return true;
    }

    /** Between the leap and its second click: remembers that the button was let go, and ends the leap where he lands. */
    private void awaitSecondClick(Hero hero) {
        if (ticksReleased < RELEASE_TICKS) ticksReleased = hero.getController().isUseHeld() ? 0 : ticksReleased + 1;
        if (!hero.getController().isOnGround()) leftGround = true;
        else if (leftGround || ticksSinceLaunch() >= secondClickAfterTicks) cancel(hero);
    }

    @Override
    protected Vector resolveLaunchVelocity(Hero hero, Vector aimDirection) {
        if (launchOnly && !sneakFirstDash) {
            return aimDirection.clone().normalize()
                    .multiply(sneakLaunchSpeed)
                    .add(new Vector(0, sneakLaunchVerticalBoost, 0));
        }
        return super.resolveLaunchVelocity(hero, aimDirection);
    }

    @Override
    protected void onLaunch(Hero hero, Vector launchVelocity) {
        carryVelocity = launchVelocity;
    }

    @Override
    protected void onRiseTick(Hero hero) {
        if (sneakCancels(hero)) {
            cancel(hero);
            return;
        }
        if (!descendsAutomatically()) {
            awaitSecondClick(hero);
            // The carry lasts as long as it does on a leap that slams by itself.
            if (!isActive() || ticksSinceLaunch() >= descentDelayTicks()) return;
        }
        LivingEntity self = hero.getController().getEntity();
        Hitbox.sphere(hero.getController().getCenter(), riseRadius)
                .exclude(self)
                .excludeTeammates(self)
                .filter(victim -> PracticeManager.isWithinPracticeBounds(hero, victim.getLocation()))
                .shareHitHistory(riseHitHistory)
                .onHit((victim, loc) -> onRiseHit(hero, victim))
                .check();
    }

    /** On a sneak leap he is already sneaking, and there is no slam to cancel. */
    private boolean sneakCancels(Hero hero) {
        return !launchOnly && hero.getController().isSneaking();
    }

    private void onRiseHit(Hero hero, LivingEntity victim) {
        playHitFeedback(hero, victim);
        // Magnitude KB_DIVISOR along the raw launch velocity comes out as exactly that velocity.
        hit(hero, victim)
                .damage(riseDamage)
                .knockback(Interactions.KB_DIVISOR)
                .direction(carryVelocity.clone())
                .processDirection(false)
                .staticKnockback()
                .useDealtMultiplier(false)
                .execute();
    }

    @Override
    protected boolean onDescentHitCustom(Hero hero, LivingEntity victim, Vector descentDirection,
                                         Map<UUID, Long> descentHits) {
        strikeOnDescent(hero, victim, descentDirection);

        // Pop the AoE at the contact point, skipping anyone already hit by the descent itself. The hitbox only
        // records this victim once its callbacks are done, so they are added here.
        Map<UUID, Long> alreadyHit = new HashMap<>(descentHits);
        alreadyHit.put(victim.getUniqueId(), System.currentTimeMillis());
        Location popCenter = hero.getController().getCenter();
        popSlamAoe(hero, popCenter, descentDirection, alreadyHit, false);

        // Give Mr. Monster a small upward pop-up boost and stop the descent immediately.
        Vector bounce = hero.getController().getVelocity().multiply(0.35);
        bounce.setY(contactBounceY);
        hero.getController().setVelocity(bounce);

        finishLeapEarly(hero);
        return true;
    }

    @Override
    protected void onLandingContact(Hero hero, LivingEntity victim, Vector descentDirection) {
        strikeOnDescent(hero, victim, descentDirection);
    }

    private void strikeOnDescent(Hero hero, LivingEntity victim, Vector descentDirection) {
        playHitFeedback(hero, victim);
        hit(hero, victim)
                .damage(damage)
                .knockback(knockback)
                .direction(horizontalDir(descentDirection))
                .pitch(aoeKbAngleDeg)
                .execute();
    }

    @Override
    protected void onDescentTick(Hero hero, int ticksDescending) {
        if (ticksDescending == jumpsReturnTicks) hero.getMobility().unblockJumps(hero, this);
    }

    @Override
    public void onDoubleJump(Hero hero) {
        super.onDoubleJump(hero);
        // Only possible once a missed slam has given the jumps back: he is flying again, not slamming.
        if (isDescending()) cancel(hero);
    }

    @Override
    protected void onCustomLanding(Hero hero, Location landingLoc, Vector descentDirection,
                                   Map<UUID, Long> descentHits) {
        popSlamAoe(hero, landingLoc, descentDirection, descentHits, true);
        MonsterKit.plantEcho(hero, landingLoc);
    }

    private void popSlamAoe(Hero hero, Location center, Vector descentDirection,
                            Map<UUID, Long> excludedHits, boolean playCrater) {
        PracticeArena arena = PracticeManager.practiceArenaOf(hero);
        if (arena != null && !arena.contains(center)) return;

        aoeSound.play(center, hero.getController());
        double visualRadius = arena != null ? Math.min(aoeRadius, arena.maxRadiusInsideXZ(center)) : aoeRadius;
        aoeImpactVisual.play(center, new Vector(0, 1, 0), visualRadius, hero.getSkin().getId());
        if (playCrater && aoeCrater != null) {
            aoeCrater.play(center, aoeRadius, loc -> arena == null || arena.contains(loc));
        }

        LivingEntity self = hero.getController().getEntity();
        Vector kbDir = horizontalDir(descentDirection);
        Map<UUID, Long> hitHistory = new HashMap<>(excludedHits);

        Hitbox.sphere(center, aoeRadius)
                .exclude(self)
                .excludeTeammates(self)
                .filter(victim -> arena == null || arena.contains(victim.getLocation()))
                .checkWalls(!aoePiercesWalls)
                .shareHitHistory(hitHistory)
                .onHit(victim -> {
                    aoeHitSound.play(victim.getEyeLocation(), hero.getController());
                    hit(hero, victim)
                            .damage(aoeDamage)
                            .knockback(aoeKnockback)
                            .direction(kbDir)
                            .pitch(aoeKbAngleDeg)
                            .execute();
                })
                .check();
    }

    private static Vector horizontalDir(Vector descentDirection) {
        Vector h = descentDirection.clone().setY(0);
        if (h.lengthSquared() < 1e-6) {
            return new Vector(1, 0, 0);
        }
        return h.normalize();
    }

    @Override
    protected boolean skipsDescent(Hero hero) {
        return launchOnly || sneakCancels(hero) || !slamReachesGround(hero);
    }

    private boolean slamReachesGround(Hero hero) {
        return WallDetection.fallReachesFloor(hero.getController().getLocation(), descentVelocity(hero),
                hero.getAttributes().getGravity(), slamGroundCheck);
    }

    @Override
    protected void onLeapEnd(Hero hero) {
        riseHitHistory.clear();
        launchOnly = false;
        hero.getMobility().unblockJumps(hero, this);
    }
}
