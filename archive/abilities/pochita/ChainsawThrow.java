package me.stolyy.heroes.ability.kit.pochita;

import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.ability.template.Projectile;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.HeroManager;
import me.stolyy.heroes.hero.mechanics.StatusEffects;
import me.stolyy.heroes.physics.WallDetection;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.CosmeticManager;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.AbstractDisplayBuilder;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import me.stolyy.heroes.vfx.effect.VisualEffect;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;

/**
 * Pokita1's Q ({@code type: chainsawthrow}, {@code activation: DROP}): throws his chainsaw. An enemy hit
 * with a wall close behind them is moved against it and pinned there ({@code pin_status:}); anyone else
 * takes light damage and knockback, and the saw drops to the floor below them. It comes back after
 * {@code return_seconds}, or when he gets within {@code pickup_radius} of where it lies, but not while it
 * still pins someone. The cooldown starts when it is back.
 */
public class ChainsawThrow extends Projectile {
    private static final Vector DOWN = new Vector(0, -1, 0);
    private static final double WALL_SWEEP_STEP = 0.05;

    private final double pinWallDistance;
    private final int returnTicks;
    private final double pickupRadius;
    private final String thrownHeldSkin;
    private final StatusEffects.Spec pinStatus;
    private final SoundEffect pinSound;
    private final SoundEffect returnSound;
    private final VisualEffect pinVisual;

    private boolean sawOut;
    private int returnTicksLeft;
    private @Nullable Location stuckLoc;
    private @Nullable ItemDisplay stuckDisplay;
    private @Nullable LivingEntity pinnedVictim;

    public ChainsawThrow(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.pinWallDistance = Configs.requireDouble(this.config, "pin_wall_distance");
        this.returnTicks = (int) Math.round(Configs.requireDouble(this.config, "return_seconds") * Heroes.TICKS_PER_SECOND);
        this.pickupRadius = Configs.requireDouble(this.config, "pickup_radius");
        this.thrownHeldSkin = Configs.requireString(this.config, "thrown_held_skin");
        this.pinStatus = StatusEffects.Spec.fromConfig(this.config, "pin_status");
        this.pinSound = new SoundEffect(Configs.requireSection(this.config, "visuals.pin_sound"));
        this.returnSound = new SoundEffect(Configs.requireSection(this.config, "visuals.return_sound"));
        this.pinVisual = new VisualEffect(Configs.requireSection(this.config, "visuals.pin_visual"));
    }

    @Override
    protected boolean canUse(Hero hero) {
        return !sawOut;
    }

    @Override
    public boolean isDeployed(Hero hero) {
        return sawOut;
    }

    @Override
    public void perform(Hero hero) {
        sawOut = true;
        returnTicksLeft = returnTicks;
        CosmeticManager.setHeldModel(hero, CosmeticManager.defaultHeldTexture(hero), thrownHeldSkin);
        hero.getController().getEntity().swingMainHand();
        super.perform(hero);
    }

    @Override
    protected void applyInteraction(Hero attacker, LivingEntity victim, Location hitLoc) {
        Vector flat = currentDirection.clone().setY(0);
        RayTraceResult wall = wallBehind(attacker, victim, flat);
        // No knockback on a pin: the push would carry the victim off the wall.
        boolean landed = hit(attacker, victim)
                .damage(calcDamage(attacker, victim))
                .knockback(wall != null ? 0 : calcKnockback(attacker, victim))
                .direction(currentDirection)
                .execute();
        // The hit can end the match, which has already taken the saw back.
        if (!sawOut) return;
        if (wall != null && landed && canBePinned(victim)) {
            pin(attacker, victim, flat.normalize(), wall);
        } else {
            dropToFloor(attacker, hitLoc);
        }
    }

    /** The wall within {@code pin_wall_distance} behind {@code victim}, looking level along {@code flat}. */
    private @Nullable RayTraceResult wallBehind(Hero attacker, LivingEntity victim, Vector flat) {
        if (flat.lengthSquared() < 1.0E-6) return null;
        Location center = victim.getBoundingBox().getCenter().toLocation(victim.getWorld());
        double reach = PracticeManager.clampPracticeRange(attacker, center, flat, pinWallDistance);
        return solidHit(center, flat, reach);
    }

    /** The block hit from {@code start}, or null for none or a barrier. */
    private static @Nullable RayTraceResult solidHit(Location start, Vector direction, double range) {
        RayTraceResult hit = WallDetection.rayTraceBlock(start, direction, range);
        return hit != null && hit.getHitBlock().getType() != Material.BARRIER ? hit : null;
    }

    private static boolean canBePinned(LivingEntity victim) {
        if (victim.isDead()) return false;
        Hero hero = HeroManager.getHero(victim);
        return hero == null || !(hero.isRespawning() || hero.isEliminated());
    }

    private void pin(Hero attacker, LivingEntity victim, Vector flat, RayTraceResult wall) {
        moveAgainstWall(victim, flat, wall);
        // Applied after the move: the hold keeps them where they stand when it starts.
        if (StatusEffects.applyTo(victim, pinStatus, this, attacker, null)) pinnedVictim = victim;
        Location chest = victim.getBoundingBox().getCenter().toLocation(victim.getWorld());
        plant(attacker, chest, flat);
        pinSound.play(chest, attacker.getController());
        pinVisual.play(chest, flat, attacker.getSkin().getId());
    }

    private static void moveAgainstWall(LivingEntity victim, Vector flat, RayTraceResult wall) {
        Location feet = victim.getLocation();
        double distance = wall.getHitPosition().distance(victim.getBoundingBox().getCenter());
        Location flush = WallDetection.sweepClearPath(victim.getWorld(), feet, feet.clone().add(flat.clone().multiply(distance)),
                victim.getWidth(), victim.getHeight(), WALL_SWEEP_STEP);
        if (flush == null) return;
        Hero hero = HeroManager.getHero(victim);
        if (hero != null) hero.getController().teleport(flush);
        else victim.teleport(flush);
    }

    /** Lays the saw on the floor below {@code from}. With no floor there it is not planted and comes straight back. */
    private void dropToFloor(Hero hero, Location from) {
        double drop = from.getY() - from.getWorld().getMinHeight() + 1.0;
        RayTraceResult floor = solidHit(from, DOWN, PracticeManager.clampPracticeRange(hero, from, DOWN, drop));
        if (floor != null) plant(hero, floor.getHitPosition().toLocation(from.getWorld()), DOWN);
    }

    @Override
    public void onHitWall(Hero hero, Location location) {
        super.onHitWall(hero, location);
        plant(hero, location, currentDirection);
    }

    private void plant(Hero hero, Location at, Vector direction) {
        stuckLoc = at;
        stuckDisplay = projVisual.spawnDisplay(at, hero.getSkin().getId());
        AbstractDisplayBuilder.orient(stuckDisplay, direction, projVisual.modelBackOffset());
    }

    /** Every flight ends here, so a saw that stuck nowhere (out of range, over the void) comes straight back. */
    @Override
    protected void onInstanceEnded(Hero hero, ProjectileInstance instance) {
        if (sawOut && stuckLoc == null) returnSaw(hero);
    }

    @Override
    protected void onProjectileTick(Hero hero) {
        if (!sawOut) return;
        returnTicksLeft--;
        if (returnTicksLeft <= 0 || canPickUp(hero)) returnSaw(hero);
    }

    private boolean canPickUp(Hero hero) {
        if (stuckLoc == null) return false;
        if (pinnedVictim != null && StatusEffects.hasFrom(pinnedVictim, this)) return false;
        return hero.getController().getCenter().distanceSquared(stuckLoc) <= pickupRadius * pickupRadius;
    }

    private void returnSaw(Hero hero) {
        takeBack(hero);
        returnSound.play(hero.getController().getLocation(), hero.getController());
        resolveCooldown(hero);
    }

    /** Clears the saw from the world, in flight or stuck, and puts it back in his hand. */
    private void takeBack(Hero hero) {
        if (!sawOut) return;
        sawOut = false;
        pinnedVictim = null;
        stuckLoc = null;
        if (stuckDisplay != null) stuckDisplay.remove();
        stuckDisplay = null;
        for (ProjectileInstance flight : new ArrayList<>(activeProjectiles)) flight.cleanup();
        CosmeticManager.setHeldModel(hero, CosmeticManager.defaultHeldTexture(hero));
    }

    @Override
    public void onDeath(Hero hero) {
        super.onDeath(hero);
        StatusEffects.removeAllFrom(this);
        takeBack(hero);
    }

    @Override
    public void onOwnerLost(Hero hero) {
        StatusEffects.removeAllFrom(this);
        takeBack(hero);
        super.onOwnerLost(hero);
    }
}
