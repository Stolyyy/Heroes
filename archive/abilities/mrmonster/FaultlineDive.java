package me.stolyy.heroes.ability.kit.mrmonster;

import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.HeroManager;
import me.stolyy.heroes.hero.mechanics.StatusEffects;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.physics.Interactions;
import me.stolyy.heroes.physics.WallDetection;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.Vector;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Airborne form of Mr. Monster's Faultline ({@code type: faultlinedunk}). With a real floor below, he dives straight
 * down, catches every airborne enemy in his path and drags them along; where he lands he slams his hands, dazes
 * everyone in {@code landing_radius} and sets off his {@link SeismicEcho}. Over the void it is a plain
 * {@link HandSlam} where he is.
 */
public class FaultlineDunk extends HandSlam {
    private final boolean blockDuringPrimary;
    private final double plungeVelocity;
    private final double plungeGroundCheck;
    private final double catchRadius;
    private final int maxDiveTicks;
    private final double dragPull;
    private final double dragReleaseDistance;
    private final double landingRadius;
    private final StatusEffects.Spec dragStatus;
    private final StatusEffects.Spec landingDaze;

    /** Separate from the daze's source, so letting go of someone never ends the daze that follows it. */
    private final Object dragSource = new Object();

    private boolean diving;
    private int diveTicks;
    private Location sweepFrom;
    private final Map<UUID, Long> caught = new HashMap<>();
    private final Map<UUID, LivingEntity> dragged = new LinkedHashMap<>();

    public FaultlineDunk(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.blockDuringPrimary = Configs.requireBoolean(this.config, "block_during_primary");
        this.plungeVelocity = Configs.requireDouble(this.config, "plunge_velocity");
        this.plungeGroundCheck = Configs.requireDouble(this.config, "plunge_ground_check");
        this.catchRadius = Configs.requireDouble(this.config, "catch_radius");
        this.maxDiveTicks = Configs.requireInt(this.config, "max_dive_ticks");
        this.dragPull = Configs.requireDouble(this.config, "drag_pull");
        this.dragReleaseDistance = Configs.requireDouble(this.config, "drag_release_distance");
        this.landingRadius = Configs.requireDouble(this.config, "landing_radius");
        this.dragStatus = StatusEffects.Spec.fromConfigIndefinite(this.config, "drag_status");
        this.landingDaze = StatusEffects.Spec.fromConfig(this.config, "landing_daze");
        if (plungeVelocity <= 0 || plungeGroundCheck <= 0 || maxDiveTicks <= 0) {
            throw new IllegalStateException("FaultlineDunk requires plunge_velocity, plunge_ground_check and "
                    + "max_dive_ticks > 0, got " + plungeVelocity + ", " + plungeGroundCheck + " and " + maxDiveTicks);
        }
    }

    boolean isBusy() {
        return diving || isWindingUp();
    }

    @Override
    protected boolean canUse(Hero hero) {
        if (MonsterKit.isStriking(hero) || (blockDuringPrimary && MonsterKit.isLeaping(hero))) return false;
        return super.canUse(hero);
    }

    private boolean hasFloor(Hero hero) {
        return WallDetection.hasFloorBelow(hero.getController().getLocation(), plungeGroundCheck);
    }

    @Override
    protected void drawTelegraph(Hero hero) {
        if (hasFloor(hero)) playTelegraph(hero, hero.getController().getCenter(), catchRadius);
        else super.drawTelegraph(hero);
    }

    @Override
    public void perform(Hero hero) {
        if (hasFloor(hero)) startDive(hero);
        else super.perform(hero);
    }

    private void startDive(Hero hero) {
        endStall();
        hero.findAbility(MonsterLeap.class).ifPresent(leap -> leap.cancel(hero));
        diving = true;
        diveTicks = 0;
        caught.clear();
        sweepFrom = hero.getController().getCenter();
        hero.getMobility().blockJumps(hero, this);
        plunge(hero);
    }

    private void plunge(Hero hero) {
        hero.getController().setVelocity(new Vector(0, -plungeVelocity, 0));
    }

    @Override
    protected void onTick(Hero hero) {
        super.onTick(hero);
        if (diving) tickDive(hero);
    }

    private void tickDive(Hero hero) {
        // Stunned, held or grabbed: writing his velocity every tick would pull him out of it.
        boolean controlled = hero.status().blocks(StatusEffects.Restriction.MOVE)
                || hero.status().blocks(StatusEffects.Restriction.ABILITIES);
        if (controlled || ++diveTicks > maxDiveTicks) {
            cancelDive(hero);
            return;
        }
        if (hero.getController().isOnGround()) {
            land(hero);
            return;
        }
        updateHandsOverhead(hero, 1.0);
        catchAlongPath(hero);
        if (diving) dragCaught(hero);
        if (diving) plunge(hero);
    }

    private void catchAlongPath(Hero hero) {
        LivingEntity self = hero.getController().getEntity();
        Location center = hero.getController().getCenter();
        Hitbox path = Hitbox.sweptSphere(sweepFrom, center, catchRadius);
        sweepFrom = center;
        path.exclude(self)
                .excludeTeammates(self)
                .filter(victim -> PracticeManager.isWithinPracticeBounds(hero, victim.getLocation()))
                .filter(victim -> !WallDetection.isGrounded(victim))
                .shareHitHistory(caught)
                .onHit(victim -> catchVictim(hero, victim))
                .check();
    }

    private void catchVictim(Hero hero, LivingEntity victim) {
        hitSound.play(victim.getEyeLocation(), hero.getController());
        boolean accepted = hit(hero, victim).damage(damage).execute();
        // The hit can win the match, which ends the dive.
        if (!accepted || !diving || !canDrag(victim)) return;
        dragged.put(victim.getUniqueId(), victim);
        StatusEffects.applyTo(victim, dragStatus, dragSource, hero, null);
    }

    /** Held, knockback-immune and riding enemies take the hit but stay where they are. */
    private static boolean canDrag(LivingEntity victim) {
        if (MonsterGrab.isGone(victim) || victim.isInsideVehicle() || StatusEffects.isHeld(victim)) return false;
        Hero victimHero = HeroManager.getHero(victim);
        return victimHero == null || victimHero.getAttributes().getKnockbackMultiplier() > 0;
    }

    private void dragCaught(Hero hero) {
        Location center = hero.getController().getCenter();
        for (LivingEntity victim : List.copyOf(dragged.values())) {
            if (!canDrag(victim) || !drag(hero, victim, center)) {
                dragged.remove(victim.getUniqueId());
                StatusEffects.removeFrom(victim, dragSource);
            }
            if (!diving) return;
        }
    }

    /**
     * Gives a caught victim his dive velocity, plus up to {@code drag_pull} toward his height: their client starts
     * falling a moment after his. Returns false when they got away.
     */
    private boolean drag(Hero hero, LivingEntity victim, Location center) {
        Vector offset = center.toVector().subtract(victim.getBoundingBox().getCenter());
        if (!victim.getWorld().equals(center.getWorld()) || offset.length() > dragReleaseDistance) return false;
        double catchUp = Math.max(-dragPull, Math.min(dragPull, offset.getY()));
        // Magnitude KB_DIVISOR along the raw direction comes out as exactly that velocity. Static and
        // non-additive, but mitigated, so a victim's knockback-taken multiplier still applies.
        return Interactions.on(hero.getController().getEntity(), victim)
                .abilityName(getName())
                .knockback(Interactions.KB_DIVISOR)
                .direction(new Vector(0, catchUp - plungeVelocity, 0))
                .processDirection(false)
                .staticKnockback()
                .useMitigation(true)
                .useDealtMultiplier(false)
                .execute();
    }

    @Override
    public void onLand(Hero hero) {
        super.onLand(hero);
        if (diving) land(hero);
    }

    private void land(Hero hero) {
        catchAlongPath(hero);
        if (!diving) return;

        Set<LivingEntity> dazed = new LinkedHashSet<>(dragged.values());
        endDive(hero);

        Location landing = hero.getController().getLocation();
        swingHands(hero, landing);
        LivingEntity self = hero.getController().getEntity();
        dazed.addAll(Hitbox.sphere(hero.getController().getCenter(), landingRadius)
                .harmless()
                .exclude(self)
                .excludeTeammates(self)
                .filter(victim -> PracticeManager.isWithinPracticeBounds(hero, victim.getLocation()))
                .checkWalls(true)
                .get());
        for (LivingEntity victim : dazed) {
            // An empty interaction: it hits nothing, but it is what decides whether they can be touched at all.
            boolean accepted = Interactions.on(self, victim).abilityName(getName()).execute();
            if (accepted) StatusEffects.applyTo(victim, landingDaze, this, hero, null);
        }
        MonsterKit.plantEcho(hero, landing);
    }

    @Override
    public void onKnockbackTaken(Hero hero, Entity source, Vector knockback) {
        super.onKnockbackTaken(hero, source, knockback);
        if (diving && knockback.lengthSquared() > 0) cancelDive(hero);
    }

    private void cancelDive(Hero hero) {
        endDive(hero);
        clearHands();
    }

    /** Lets go of everyone and gives his double jumps back; the hands are left to the caller. */
    private void endDive(Hero hero) {
        if (!diving) return;
        diving = false;
        dragged.clear();
        StatusEffects.removeAllFrom(dragSource);
        hero.getMobility().unblockJumps(hero, this);
    }

    @Override
    public void onDeath(Hero hero) {
        super.onDeath(hero);
        endDive(hero);
        StatusEffects.removeAllFrom(this);
    }

    @Override
    public void onOwnerLost(Hero hero) {
        super.onOwnerLost(hero);
        endDive(hero);
        StatusEffects.removeAllFrom(this);
    }
}
