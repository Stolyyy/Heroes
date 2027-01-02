// Redpool's first Sword Throw: pins enemies to walls and readies Quick Draw. Replaced 2027-01-01 (hard to hit, didn't fit the kit).
package me.stolyy.heroes.ability.kit.redpool;

import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.ability.Ability;
import me.stolyy.heroes.ability.template.Projectile;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.mechanics.StatusEffects;
import me.stolyy.heroes.physics.WallDetection;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.AbstractDisplayBuilder;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import me.stolyy.heroes.vfx.effect.VisualEffect;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;

/**
 * Sword Throw (Q passive, {@code type: swordthrow}, {@code activation: DROP}): throws the katana in
 * Redpool's off hand, which this ability keeps there on kits whose primary doesn't. While it is out
 * (flying or stuck) {@link KatanaDash} has one dash. Hitting an enemy near a wall pins them to it with the
 * {@code pin_status:} block; otherwise it deals light damage and knockback. It comes back after
 * {@code return_seconds}, or early when he passes within {@code pickup_radius} of it or hits the pinned
 * victim. Getting it back early during a {@link QuickDraw} readies the next one ({@code pickup_readies_dash}).
 */
public class SwordThrow extends Projectile {
    private final double pinWallDistance;
    private final int returnTicks;
    private final double pickupRadius;
    private final boolean pickupReadiesDash;
    private final StatusEffects.Spec pinStatus;
    private final SoundEffect pinSound;
    private final SoundEffect returnSound;
    private final VisualEffect pinVisual;

    private boolean swordOut = false;
    private int returnTicksLeft = 0;
    private @Nullable Location stuckLoc;
    private @Nullable ItemDisplay stuckDisplay;
    private @Nullable UUID pinnedVictimId;
    private @Nullable Location lastCenter;
    private int offhandSyncTick;

    public SwordThrow(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.pinWallDistance = Configs.requireDouble(this.config, "pin_wall_distance");
        this.returnTicks = (int) Math.round(Configs.requireDouble(this.config, "return_seconds") * Heroes.TICKS_PER_SECOND);
        this.pickupRadius = Configs.requireDouble(this.config, "pickup_radius");
        this.pickupReadiesDash = Configs.requireBoolean(this.config, "pickup_readies_dash");
        this.pinStatus = StatusEffects.Spec.fromConfig(this.config, "pin_status");
        this.pinSound = SoundEffect.optional(this.config, "visuals.pin_sound");
        this.returnSound = SoundEffect.optional(this.config, "visuals.return_sound");
        this.pinVisual = VisualEffect.optional(this.config, "visuals.pin_visual");
    }

    static boolean isOut(Hero hero) {
        return hero.findAbility(SwordThrow.class).map(sword -> sword.swordOut).orElse(false);
    }

    @Override
    protected boolean canUse(Hero hero) {
        return !swordOut && NotDeadYet.arms(hero) >= 2 && super.canUse(hero);
    }

    @Override
    public void perform(Hero hero) {
        swordOut = true;
        returnTicksLeft = returnTicks;
        pinnedVictimId = null;
        clearStuck();
        syncOffhand(hero);
        hero.getController().getEntity().swingOffHand();
        super.perform(hero);
    }

    @Override
    protected void applyInteraction(Hero attacker, LivingEntity victim, Location hitLoc) {
        Vector dir = currentDirection != null && currentDirection.lengthSquared() > 1e-6
                ? currentDirection.clone().normalize()
                : attacker.getController().getEyeLocation().getDirection().normalize();

        Location victimCenter = victim.getBoundingBox().getCenter().toLocation(victim.getWorld());
        RayTraceResult behindWall = WallDetection.rayTraceBlock(victimCenter, dir, pinWallDistance);
        boolean nearWall = behindWall != null && behindWall.getHitBlock() != null
                && behindWall.getHitBlock().getType() != Material.BARRIER;

        if (nearWall) {
            // Hit with zero knockback so pin hold keeps them nailed against the wall.
            boolean landed = hit(attacker, victim)
                    .damage(calcDamage(attacker, victim))
                    .knockback(0.0)
                    .direction(dir)
                    .execute();
            if (landed) {
                pinnedVictimId = victim.getUniqueId();
                StatusEffects.applyTo(victim, pinStatus, this, attacker, () -> {
                    if (victim.getUniqueId().equals(pinnedVictimId)) pinnedVictimId = null;
                });
                Location pinPos = behindWall.getHitPosition().toLocation(victim.getWorld())
                        .subtract(dir.clone().multiply(0.35));
                plantSwordDisplay(attacker, pinPos, dir);
                pinSound.play(pinPos, attacker.getController());
                pinVisual.play(pinPos, dir, attacker.getSkin().getId());
            }
        } else {
            hit(attacker, victim)
                    .damage(calcDamage(attacker, victim))
                    .knockback(calcKnockback(attacker, victim))
                    .direction(dir)
                    .execute();
            plantSwordDisplay(attacker, hitLoc, dir);
        }
    }

    @Override
    public void onHitWall(Hero hero, Location location) {
        super.onHitWall(hero, location);
        if (swordOut && stuckLoc == null && PracticeManager.isWithinPracticeBounds(hero, location)) {
            Vector dir = currentDirection != null ? currentDirection.clone().normalize() : new Vector(0, 0, 1);
            plantSwordDisplay(hero, location, dir);
        }
    }

    @Override
    public void onExpire(Hero hero, Location location) {
        super.onExpire(hero, location);
        if (swordOut && stuckLoc == null) {
            returnSword(hero);
        }
    }

    private void plantSwordDisplay(Hero hero, Location loc, Vector dir) {
        clearStuck();
        stuckLoc = loc.clone();
        stuckDisplay = projVisual.spawnDisplay(stuckLoc, hero.getSkin().getId());
        if (stuckDisplay != null) {
            AbstractDisplayBuilder.orient(stuckDisplay, dir, projVisual.modelBackOffset());
        }
    }

    private void returnSword(Hero hero) {
        if (!swordOut) return;
        swordOut = false;
        returnTicksLeft = 0;
        pinnedVictimId = null;
        clearStuck();
        if (hero.getController() != null) {
            returnSound.play(hero.getController().getLocation(), hero.getController());
        }
        syncOffhand(hero);
    }

    /** He got it back himself instead of waiting for it. */
    private void pickUp(Hero hero) {
        if (pickupReadiesDash && QuickDraw.isDashing(hero)) {
            hero.requireAbility(QuickDraw.class).readyAgain();
        }
        returnSword(hero);
    }

    /** Shows the katana in his off hand, or empties the hand while the katana or the arm is gone. */
    private void syncOffhand(Hero hero) {
        Controller c = hero.getController();
        EntityEquipment eq = c != null && c.getEntity() != null ? c.getEntity().getEquipment() : null;
        if (eq == null || hero.isRespawning()) return;
        boolean held = eq.getItemInOffHand().getType() == Material.STICK;
        boolean wanted = !swordOut && NotDeadYet.arms(hero) >= 2;
        if (held != wanted) eq.setItemInOffHand(wanted ? RedpoolVfx.katanaItem(hero) : null);
    }

    private static void clearOffhand(Hero hero) {
        Controller c = hero.getController();
        EntityEquipment eq = c != null && c.getEntity() != null ? c.getEntity().getEquipment() : null;
        if (eq != null && eq.getItemInOffHand().getType() == Material.STICK) eq.setItemInOffHand(null);
    }

    private void clearStuck() {
        if (stuckDisplay != null && !stuckDisplay.isDead()) {
            stuckDisplay.remove();
        }
        stuckDisplay = null;
        stuckLoc = null;
    }

    @Override
    public void onJabHit(Hero hero, LivingEntity victim) {
        if (swordOut && pinnedVictimId != null && pinnedVictimId.equals(victim.getUniqueId())) {
            pickUp(hero);
        }
    }

    @Override
    public void onAbilityHit(Hero hero, Ability ability, LivingEntity victim) {
        if (swordOut && ability != this && pinnedVictimId != null && pinnedVictimId.equals(victim.getUniqueId())) {
            pickUp(hero);
        }
    }

    @Override
    protected void onProjectileTick(Hero hero) {
        if (hero.isRespawning() || hero.isEliminated()) {
            returnSword(hero);
            return;
        }
        if (++offhandSyncTick >= 10) {
            offhandSyncTick = 0;
            syncOffhand(hero);
        }
        Location from = lastCenter;
        lastCenter = hero.getController().getCenter();
        if (!swordOut) return;
        if (stuckLoc != null && passed(from, lastCenter, stuckLoc)) {
            pickUp(hero);
            return;
        }
        if (--returnTicksLeft <= 0) {
            returnSword(hero);
        }
    }

    /** Whether his last step came within pickup range. Checked along the whole step: a dash covers several blocks a tick. */
    private boolean passed(@Nullable Location from, Location to, Location sword) {
        if (!to.getWorld().equals(sword.getWorld())) return false;
        Vector end = to.toVector();
        Vector target = sword.toVector();
        Vector nearest = end;
        if (from != null && from.getWorld().equals(to.getWorld())) {
            Vector start = from.toVector();
            Vector step = end.clone().subtract(start);
            double lengthSq = step.lengthSquared();
            if (lengthSq > 1.0E-9) {
                double t = Math.clamp(target.clone().subtract(start).dot(step) / lengthSq, 0.0, 1.0);
                nearest = start.add(step.multiply(t));
            }
        }
        return nearest.distanceSquared(target) <= pickupRadius * pickupRadius;
    }

    @Override
    public void onDeath(Hero hero) {
        StatusEffects.removeAllFrom(this);
        returnSword(hero);
        clearOffhand(hero);
        lastCenter = null;
        super.onDeath(hero);
    }

    @Override
    public void onOwnerLost(Hero hero) {
        StatusEffects.removeAllFrom(this);
        clearStuck();
        swordOut = false;
        pinnedVictimId = null;
        clearOffhand(hero);
        super.onOwnerLost(hero);
    }
}
