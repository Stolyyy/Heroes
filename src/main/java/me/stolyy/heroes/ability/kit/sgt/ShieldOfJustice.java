package me.stolyy.heroes.ability.kit.sgt;

import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.mechanics.StatusEffects;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.CosmeticManager;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.AbstractDisplayBuilder;
import me.stolyy.heroes.vfx.effect.ItemBuilder;
import me.stolyy.heroes.vfx.effect.ItemDisplayBuilder;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import me.stolyy.heroes.vfx.effect.VisualEffect;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;

/**
 * Sgt's ultimate ({@code type: shieldofjustice}): pins Sgt invulnerably in place (usable midair)
 * while an animated shield display lifts overhead, slams down to his feet triggering a map-wide
 * shockwave of justice, and holds briefly at the bottom before releasing him.
 */
public class ShieldOfJustice extends BaseAbility {
    private final double minKbPitchDeg;
    private final int liftTicks;
    private final int slamTicks;
    private final int lingerTicks;
    private final float shieldScale;
    private final StatusEffects.Spec selfStatus;
    private final SoundEffect activationSound;
    private final SoundEffect windupSound;
    private final SoundEffect hitSound;
    private final VisualEffect blastVisual;

    private boolean animating = false;
    private int animTick = 0;
    private @Nullable ItemDisplay shieldDisplay;
    private @Nullable ItemStack savedMainHand;
    private Vector lockedForward = new Vector(0, 0, 1);

    public ShieldOfJustice(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.minKbPitchDeg = Configs.requireDouble(this.config, "min_kb_pitch_deg");
        if (!Double.isFinite(minKbPitchDeg) || minKbPitchDeg < -90.0 || minKbPitchDeg > 90.0) {
            throw new IllegalStateException("ShieldOfJustice min_kb_pitch_deg must be in [-90, 90], got " + minKbPitchDeg);
        }
        this.liftTicks = Configs.requireInt(this.config, "lift_ticks");
        this.slamTicks = Configs.requireInt(this.config, "slam_ticks");
        this.lingerTicks = Configs.requireInt(this.config, "linger_ticks");
        this.shieldScale = (float) Configs.requireDouble(this.config, "shield_scale");
        if (liftTicks <= 0 || slamTicks <= 0 || lingerTicks < 0) {
            throw new IllegalStateException("ShieldOfJustice requires lift_ticks > 0, slam_ticks > 0, linger_ticks >= 0");
        }
        this.selfStatus = StatusEffects.Spec.fromConfigIndefinite(this.config, "self_status");
        this.activationSound = SoundEffect.optional(this.config, "visuals.activation_sound");
        this.windupSound = new SoundEffect(Configs.requireSection(this.config, "visuals.windup_sound"));
        this.hitSound = new SoundEffect(Configs.requireSection(this.config, "visuals.hit_sound"));
        this.blastVisual = new VisualEffect(Configs.requireSection(this.config, "visuals.blast_visual"));
    }

    @Override
    protected boolean canUse(Hero hero) {
        return !animating && super.canUse(hero);
    }

    @Override
    public void perform(Hero hero) {
        Controller c = hero.getController();
        LivingEntity self = c.getEntity();

        animating = true;
        animTick = 0;
        Vector horiz = c.getEyeLocation().getDirection().setY(0);
        lockedForward = horiz.lengthSquared() < 1e-6 ? new Vector(0, 0, 1) : horiz.normalize();

        // Pin Sgt invulnerably in place for the full 3-phase slam animation.
        c.setVelocity(new Vector(0, 0, 0));
        StatusEffects.applyTo(self, selfStatus, this, hero, null);
        hero.getAttributes().addDamageTakenMultiplier(this, 0.0);
        hero.getAttributes().addKnockbackTakenMultiplier(this, 0.0);

        windupSound.play(c.getLocation(), c);
        spawnShieldDisplay(hero);
    }

    private void spawnShieldDisplay(Hero hero) {
        removeDisplay();
        Controller c = hero.getController();
        if (c == null) return;
        ItemStack shieldItem = c.getInventoryItem(CosmeticManager.SLOT_PRIMARY);
        if (shieldItem != null && !shieldItem.getType().isAir()) {
            savedMainHand = shieldItem.clone();
            c.setInventoryItem(CosmeticManager.SLOT_PRIMARY, null);
        } else {
            savedMainHand = null;
        }
        ItemStack item = savedMainHand != null
                ? savedMainHand.clone()
                : ItemBuilder.from(Material.STICK).modelData("sgt", "shield", CosmeticManager.resolvedHeldSkin(hero)).build();
        Location start = shieldPoseLocation(c.getLocation(), 0.75, 0.45);
        shieldDisplay = ItemDisplayBuilder.create(start)
                .item(item)
                .scale(shieldScale)
                .oriented(lockedForward, 0.0)
                .interpolationDuration(2)
                .teleportDuration(2)
                .spawn();
    }

    private Location shieldPoseLocation(Location feet, double yOffset, double forwardOffset) {
        return feet.clone()
                .add(lockedForward.clone().multiply(forwardOffset))
                .add(0, yOffset, 0);
    }

    @Override
    protected void onTick(Hero hero) {
        if (!animating) return;
        Controller c = hero.getController();
        if (c == null || c.getEntity() == null || hero.isRespawning() || hero.isEliminated()) {
            endAnimation(hero);
            return;
        }

        animTick++;
        int slamEnd = liftTicks + slamTicks;
        int totalTicks = slamEnd + lingerTicks;

        if (animTick <= liftTicks) {
            // Phase 1: lift and hold shield above head, slightly forward.
            double t = Math.min(1.0, animTick / (double) Math.max(1, liftTicks - 3));
            double y = 1.2 + 1.25 * t;
            double fwd = 0.45 + 0.15 * t;
            Vector dir = lockedForward.clone().multiply(0.75).add(new Vector(0, 0.65, 0)).normalize();
            moveDisplay(shieldPoseLocation(c.getLocation(), y, fwd), dir);
        } else if (animTick <= slamEnd) {
            // Phase 2: rapid slam descent to Sgt's feet.
            double t = (animTick - liftTicks) / (double) slamTicks;
            double y = 2.45 - 2.30 * t;
            double fwd = 0.60 + 0.10 * t;
            Vector dir = lockedForward.clone().multiply(0.4).add(new Vector(0, -0.9, 0)).normalize();
            moveDisplay(shieldPoseLocation(c.getLocation(), y, fwd), dir);
            if (animTick == slamEnd) {
                triggerShockwave(hero);
            }
        } else if (animTick <= totalTicks) {
            // Phase 3: brief hold at the slammed pose before unpinning.
            Vector dir = lockedForward.clone().multiply(0.3).add(new Vector(0, -0.95, 0)).normalize();
            moveDisplay(shieldPoseLocation(c.getLocation(), 0.15, 0.70), dir);
        }

        if (animTick >= totalTicks) {
            endAnimation(hero);
        }
    }

    private void moveDisplay(Location loc, Vector dir) {
        if (shieldDisplay != null && !shieldDisplay.isDead()) {
            AbstractDisplayBuilder.follow(shieldDisplay, loc, dir, 0.0);
        }
    }

    private void triggerShockwave(Hero hero) {
        LivingEntity self = hero.getController().getEntity();
        activationSound.play(hero.getController().getLocation(), hero.getController());
        blastVisual.play(hero.getController().getLocation());

        Hitbox.sphere(hero.getController().getCenter(), radius)
                .exclude(self)
                .excludeTeammates(self)
                .filter(victim -> PracticeManager.isWithinPracticeBounds(hero, victim.getLocation()))
                .onHit(victim -> {
                    hitSound.play(victim.getEyeLocation(), hero.getController());
                    Vector direction = clampKnockbackPitch(
                            victim.getBoundingBox().getCenter().subtract(self.getBoundingBox().getCenter()),
                            self);
                    hit(hero, victim)
                            .damage(damage)
                            .knockback(knockback)
                            .direction(direction)
                            .execute();
                })
                .check();
    }

    private void endAnimation(Hero hero) {
        if (!animating) return;
        animating = false;
        animTick = 0;
        removeDisplay();
        if (savedMainHand != null && hero.getController() != null) {
            hero.getController().setInventoryItem(CosmeticManager.SLOT_PRIMARY, savedMainHand);
        }
        savedMainHand = null;
        StatusEffects.removeAllFrom(this);
        hero.getAttributes().removeDamageTakenModifier(this);
        hero.getAttributes().removeKnockbackTakenModifier(this);
    }

    private void removeDisplay() {
        if (shieldDisplay != null && !shieldDisplay.isDead()) {
            shieldDisplay.remove();
        }
        shieldDisplay = null;
    }

    @Override
    public void onDeath(Hero hero) {
        endAnimation(hero);
        super.onDeath(hero);
    }

    @Override
    public void onOwnerLost(Hero hero) {
        endAnimation(hero);
        super.onOwnerLost(hero);
    }

    private Vector clampKnockbackPitch(Vector direction, LivingEntity self) {
        if (direction.lengthSquared() >= 1e-6) {
            Vector norm = direction.clone().normalize();
            double pitchDeg = Math.toDegrees(Math.asin(Math.max(-1.0, Math.min(1.0, norm.getY()))));
            if (pitchDeg >= minKbPitchDeg) {
                return direction;
            }
        }
        Vector horiz = new Vector(direction.getX(), 0.0, direction.getZ());
        if (horiz.lengthSquared() < 1e-6) {
            double yawRad = Math.toRadians(self.getLocation().getYaw());
            horiz = new Vector(-Math.sin(yawRad), 0.0, Math.cos(yawRad));
        } else {
            horiz.normalize();
        }
        double rad = Math.toRadians(minKbPitchDeg);
        return horiz.multiply(Math.cos(rad)).setY(Math.sin(rad));
    }
}
