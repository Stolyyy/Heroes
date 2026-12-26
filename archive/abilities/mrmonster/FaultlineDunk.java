package me.stolyy.heroes.ability.kit.mrmonster;

import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.physics.WallDetection;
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
 * Airborne form of Mr. Monster's Faultline ({@code type: faultlinedunk}): a Donkey Kong
 * Forward-Air-style meteor dunk. Raises two animated skin-matched hands overhead during the windup
 * and slams them downward on impact so both players can clearly read the strike zone and timing.
 */
public class FaultlineDunk extends BaseAbility {
    private static final double HAND_SIDE_SPREAD = 0.55;
    private static final float HAND_SCALE = 1.15f;
    private static final int SLAM_SWING_TICKS = 3;
    private static final int SLAM_LINGER_TICKS = 4;

    private final double forwardOffset;
    private final double verticalOffset;
    private final double kbAngle;
    private final double groundKbAngle;
    private final int stallTicks;
    private final double stallMinY;
    private final double plungeVelocity;
    private final double plungeGroundCheck;
    private final boolean blockDuringPrimary;

    private final SoundEffect dunkSound;
    private final SoundEffect hitSound;
    private final VisualEffect dunkVisual;
    private final VisualEffect telegraphVisual;

    private int stallTicksLeft = 0;
    private int windupTotalTicks = 1;
    private int windupElapsedTicks = 0;
    private int slamElapsedTicks = -1;
    private @Nullable ItemDisplay leftHand;
    private @Nullable ItemDisplay rightHand;

    public FaultlineDunk(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.forwardOffset = Configs.requireDouble(this.config, "forward_offset");
        this.verticalOffset = Configs.requireDouble(this.config, "vertical_offset");
        this.kbAngle = Configs.requireDouble(this.config, "kb_angle");
        this.groundKbAngle = Configs.requireDouble(this.config, "ground_kb_angle");
        this.stallTicks = Configs.requireInt(this.config, "stall_ticks");
        this.stallMinY = Configs.requireDouble(this.config, "stall_min_y");
        this.plungeVelocity = Configs.requireDouble(this.config, "plunge_velocity");
        this.plungeGroundCheck = Configs.requireDouble(this.config, "plunge_ground_check");
        this.blockDuringPrimary = Configs.requireBoolean(this.config, "block_during_primary");
        if (plungeVelocity < 0 || plungeGroundCheck <= 0) {
            throw new IllegalStateException("FaultlineDunk requires plunge_velocity >= 0 and plunge_ground_check > 0, got "
                    + plungeVelocity + " and " + plungeGroundCheck);
        }
        this.dunkSound = new SoundEffect(Configs.requireSection(this.config, "visuals.dunk_sound"));
        this.hitSound = new SoundEffect(Configs.requireSection(this.config, "visuals.hit_sound"));
        this.dunkVisual = new VisualEffect(Configs.requireSection(this.config, "visuals.dunk_visual"));
        this.telegraphVisual = new VisualEffect(Configs.requireSection(this.config, "visuals.telegraph_visual"));
    }

    @Override
    protected boolean canUse(Hero hero) {
        if (blockDuringPrimary && hero.findAbility(MonsterLeap.class).map(MonsterLeap::isActive).orElse(false)) {
            return false;
        }
        return super.canUse(hero);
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

        if (stallTicksLeft <= 0) return;
        if (hero.isRespawning() || hero.isEliminated() || hero.getController() == null) {
            stallTicksLeft = 0;
            clearHands();
            return;
        }
        stallTicksLeft--;
        Vector vel = hero.getController().getVelocity();
        if (vel.getY() < stallMinY) {
            vel.setY(stallMinY);
            hero.getController().setVelocity(vel);
        }
    }

    private void spawnHands(Hero hero) {
        clearHands();
        if (hero.getController() == null) return;
        ItemStack handItem = resolveHandItem(hero);
        Vector horiz = horizontalAim(hero);
        Location eye = hero.getController().getEyeLocation();
        Vector side = rightVector(horiz);

        Location leftLoc = eye.clone().add(side.clone().multiply(-HAND_SIDE_SPREAD)).add(0, 0.7, 0);
        Location rightLoc = eye.clone().add(side.clone().multiply(HAND_SIDE_SPREAD)).add(0, 0.7, 0);

        leftHand = ItemDisplayBuilder.create(leftLoc)
                .item(handItem.clone())
                .scale(HAND_SCALE)
                .oriented(new Vector(0, 1, 0), 0.0)
                .interpolationDuration(2)
                .teleportDuration(2)
                .spawn();
        rightHand = ItemDisplayBuilder.create(rightLoc)
                .item(handItem.clone())
                .scale(HAND_SCALE)
                .oriented(new Vector(0, 1, 0), 0.0)
                .interpolationDuration(2)
                .teleportDuration(2)
                .spawn();
    }

    private ItemStack resolveHandItem(Hero hero) {
        ItemStack held = hero.getController().getInventoryItem(CosmeticManager.SLOT_PRIMARY);
        if (held != null && !held.getType().isAir()) {
            return held.clone();
        }
        return ItemBuilder.from(Material.STICK)
                .modelData("mrmonster", "item", CosmeticManager.resolvedHeldSkin(hero))
                .build();
    }

    private void updateHandsOverhead(Hero hero, double progress) {
        if (leftHand == null || rightHand == null || hero.getController() == null) return;
        Vector horiz = horizontalAim(hero);
        Vector side = rightVector(horiz);
        Location feet = hero.getController().getLocation();
        double y = 1.9 + 0.55 * progress; // rises overhead to ~2.45 above feet
        double fwd = 0.25 + 0.30 * progress;
        double spread = HAND_SIDE_SPREAD * (1.0 - 0.35 * progress);
        Vector dir = horiz.clone().multiply(0.35).add(new Vector(0, 1.0, 0)).normalize();

        Location lLoc = feet.clone().add(horiz.clone().multiply(fwd)).add(side.clone().multiply(-spread)).add(0, y, 0);
        Location rLoc = feet.clone().add(horiz.clone().multiply(fwd)).add(side.clone().multiply(spread)).add(0, y, 0);
        if (!leftHand.isDead()) AbstractDisplayBuilder.follow(leftHand, lLoc, dir, 0.0);
        if (!rightHand.isDead()) AbstractDisplayBuilder.follow(rightHand, rLoc, dir, 0.0);
    }

    /** Pulls both hands smoothly from overhead (~2.45) down to knee level (~0.45) in front of Mr. Monster. */
    private void updateHandsSlamArc(Hero hero, double swingT) {
        if (leftHand == null || rightHand == null || hero.getController() == null) return;
        Vector horiz = horizontalAim(hero);
        Vector side = rightVector(horiz);
        Location feet = hero.getController().getLocation();

        double y = 2.45 - 2.00 * swingT;       // overhead (2.45) -> knees (0.45)
        double fwd = 0.55 + 0.45 * Math.sin(swingT * Math.PI * 0.75); // sweeps slightly out then down to knees
        double spread = 0.36;
        Vector slamDir = horiz.clone().multiply(0.45).add(new Vector(0, 1.0 - 2.0 * swingT, 0)).normalize();

        Location lLoc = feet.clone().add(horiz.clone().multiply(fwd)).add(side.clone().multiply(-spread)).add(0, y, 0);
        Location rLoc = feet.clone().add(horiz.clone().multiply(fwd)).add(side.clone().multiply(spread)).add(0, y, 0);
        if (!leftHand.isDead()) AbstractDisplayBuilder.follow(leftHand, lLoc, slamDir, 0.0);
        if (!rightHand.isDead()) AbstractDisplayBuilder.follow(rightHand, rLoc, slamDir, 0.0);
    }

    private void clearHands() {
        if (leftHand != null && !leftHand.isDead()) leftHand.remove();
        if (rightHand != null && !rightHand.isDead()) rightHand.remove();
        leftHand = null;
        rightHand = null;
        slamElapsedTicks = -1;
    }

    private static Vector rightVector(Vector horizontal) {
        Vector r = horizontal.clone().crossProduct(new Vector(0, 1, 0));
        return r.lengthSquared() < 1e-6 ? new Vector(0, 0, 1) : r.normalize();
    }

    /** Shows the dunk's hit sphere where it would land now, so it follows his aim through the windup. */
    private void drawTelegraph(Hero hero) {
        Vector horizontal = horizontalAim(hero);
        Location impactCenter = impactCenter(hero, horizontal);
        if (!PracticeManager.isWithinPracticeBounds(hero, impactCenter)) return;
        telegraphVisual.play(impactCenter, horizontal, radius, hero.getSkin().getId());
    }

    private static Vector horizontalAim(Hero hero) {
        Vector horizontal = hero.getController().getEyeLocation().getDirection().setY(0);
        if (horizontal.lengthSquared() < 1.0E-6) {
            return new Vector(1, 0, 0);
        }
        return horizontal.normalize();
    }

    private Location impactCenter(Hero hero, Vector horizontal) {
        return hero.getController().getEyeLocation()
                .add(horizontal.clone().multiply(forwardOffset))
                .add(0, verticalOffset, 0);
    }

    @Override
    public void perform(Hero hero) {
        LivingEntity self = hero.getController().getEntity();
        Vector horizontal = horizontalAim(hero);
        Location impactCenter = impactCenter(hero, horizontal);

        slamElapsedTicks = 0;
        updateHandsSlamArc(hero, 0.33);

        dunkSound.play(impactCenter, hero.getController());
        plungeIfOverFloor(hero);
        dunkVisual.play(impactCenter, horizontal, hero.getSkin().getId());

        if (!PracticeManager.isWithinPracticeBounds(hero, impactCenter)) return;

        Vector launchDir = horizontal.clone();
        Hitbox.sphere(impactCenter, radius)
                .exclude(self)
                .excludeTeammates(self)
                .filter(victim -> PracticeManager.isWithinPracticeBounds(hero, victim.getLocation()))
                .onHit(victim -> {
                    hitSound.play(victim.getEyeLocation(), hero.getController());
                    double angle = WallDetection.isGrounded(victim) ? groundKbAngle : kbAngle;
                    hit(hero, victim)
                            .damage(damage)
                            .knockback(knockback)
                            .direction(launchDir)
                            .pitch(angle)
                            .execute();
                })
                .check();
    }

    /** Ends the stall and sends Mr. Monster downward, but only when a real floor is below him. */
    private void plungeIfOverFloor(Hero hero) {
        if (plungeVelocity <= 0) return;
        if (!WallDetection.hasFloorBelow(hero.getController().getLocation(), plungeGroundCheck)) return;
        stallTicksLeft = 0;
        Vector vel = hero.getController().getVelocity();
        vel.setY(Math.min(vel.getY(), -plungeVelocity));
        hero.getController().setVelocity(vel);
    }

    @Override
    public void onDeath(Hero hero) {
        super.onDeath(hero);
        stallTicksLeft = 0;
        clearHands();
    }

    @Override
    public void onOwnerLost(Hero hero) {
        super.onOwnerLost(hero);
        stallTicksLeft = 0;
        clearHands();
    }
}
