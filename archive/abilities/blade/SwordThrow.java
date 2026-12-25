package me.stolyy.heroes.ability.kit.blade;

import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.ability.Ability;
import me.stolyy.heroes.ability.template.Projectile;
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
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;

/**
 * Blade Hero's Q passive ({@code type: swordthrow}, {@code activation: DROP}): throws his offhand
 * sword. While the sword is out (flying or stuck), his offhand visually disappears and
 * {@link BladeDash} drops to 1 dash. Hitting an enemy near a wall pins them to the wall using the
 * YAML {@code pin_status:} block; otherwise deals light damage and knockback. The sword returns
 * automatically after {@code return_ticks}, or early when Blade moves within {@code pickup_radius}
 * of the stuck sword or lands a hit on the pinned victim.
 */
public class SwordThrow extends Projectile {
    private final double pinWallDistance;
    private final int returnTicks;
    private final double pickupRadius;
    private final StatusEffects.Spec pinStatus;
    private final SoundEffect pinSound;
    private final SoundEffect returnSound;
    private final VisualEffect pinVisual;

    private boolean swordOut = false;
    private int returnTicksLeft = 0;
    private @Nullable Location stuckLoc;
    private @Nullable ItemDisplay stuckDisplay;
    private @Nullable UUID pinnedVictimId;

    public SwordThrow(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.pinWallDistance = Configs.requireDouble(this.config, "pin_wall_distance");
        this.returnTicks = (int) Math.round(Configs.requireDouble(this.config, "return_seconds") * Heroes.TICKS_PER_SECOND);
        this.pickupRadius = Configs.requireDouble(this.config, "pickup_radius");
        this.pinStatus = StatusEffects.Spec.fromConfig(this.config, "pin_status");
        this.pinSound = SoundEffect.optional(this.config, "visuals.pin_sound");
        this.returnSound = SoundEffect.optional(this.config, "visuals.return_sound");
        this.pinVisual = VisualEffect.optional(this.config, "visuals.pin_visual");
    }

    public boolean isSwordOut() {
        return swordOut;
    }

    @Override
    protected boolean canUse(Hero hero) {
        return !swordOut && super.canUse(hero);
    }

    @Override
    public void perform(Hero hero) {
        swordOut = true;
        returnTicksLeft = returnTicks;
        pinnedVictimId = null;
        clearStuck();
        hero.findAbility(BladeDash.class).ifPresent(d -> d.syncOffhand(hero));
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
        hero.findAbility(BladeDash.class).ifPresent(d -> d.syncOffhand(hero));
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
            returnSword(hero);
        }
    }

    @Override
    public void onAbilityHit(Hero hero, Ability ability, LivingEntity victim) {
        if (swordOut && ability != this && pinnedVictimId != null && pinnedVictimId.equals(victim.getUniqueId())) {
            returnSword(hero);
        }
    }

    @Override
    protected void onProjectileTick(Hero hero) {
        if (!swordOut) return;
        if (hero.isRespawning() || hero.isEliminated()) {
            returnSword(hero);
            return;
        }
        if (stuckLoc != null && hero.getController() != null && pickupRadius > 0) {
            Location myLoc = hero.getController().getCenter();
            if (myLoc.getWorld() != null && myLoc.getWorld().equals(stuckLoc.getWorld())
                    && myLoc.distanceSquared(stuckLoc) <= pickupRadius * pickupRadius) {
                returnSword(hero);
                return;
            }
        }
        if (--returnTicksLeft <= 0) {
            returnSword(hero);
        }
    }

    @Override
    public void onDeath(Hero hero) {
        StatusEffects.removeAllFrom(this);
        returnSword(hero);
        super.onDeath(hero);
    }

    @Override
    public void onOwnerLost(Hero hero) {
        StatusEffects.removeAllFrom(this);
        clearStuck();
        swordOut = false;
        pinnedVictimId = null;
        super.onOwnerLost(hero);
    }
}
