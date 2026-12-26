package me.stolyy.heroes.ability.kit.mrmonster;

import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.ability.AbilityType;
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
 * Mr. Monster's midair hand slam: raises two animated skin-matched hands overhead during the windup, then slams
 * them down in front of him while a brief stall holds him in the air, so both players can read the strike zone
 * and its timing.
 */
public class HandSlam extends BaseAbility {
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

    private final SoundEffect dunkSound;
    protected final SoundEffect hitSound;
    private final VisualEffect dunkVisual;
    protected final VisualEffect telegraphVisual;

    private int stallTicksLeft = 0;
    private int windupTotalTicks = 1;
    private int windupElapsedTicks = 0;
    private int slamElapsedTicks = -1;
    private @Nullable ItemDisplay leftHand;
    private @Nullable ItemDisplay rightHand;

    protected HandSlam(ConfigurationSection config, HeroSkin skin) {
        this(config, skin, null);
    }

    /** For an ability that owns a hand slam as a part of itself; {@code explicitType} is the owner's type. */
    HandSlam(ConfigurationSection config, HeroSkin skin, @Nullable AbilityType explicitType) {
        super(config, skin, explicitType);
        this.forwardOffset = Configs.requireDouble(this.config, "forward_offset");
        this.verticalOffset = Configs.requireDouble(this.config, "vertical_offset");
        this.kbAngle = Configs.requireDouble(this.config, "kb_angle");
        this.groundKbAngle = Configs.requireDouble(this.config, "ground_kb_angle");
        this.stallTicks = Configs.requireInt(this.config, "stall_ticks");
        this.stallMinY = Configs.requireDouble(this.config, "stall_min_y");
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

        if (stallTicksLeft <= 0) return;
        if (hero.isRespawning() || hero.isEliminated() || hero.getController() == null) {
            endStall();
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

    protected final void endStall() {
        stallTicksLeft = 0;
    }

    /** Slams the hands down where he is and hits everyone in front of him. */
    @Override
    public void perform(Hero hero) {
        LivingEntity self = hero.getController().getEntity();
        Vector horizontal = horizontalAim(hero);
        Location impactCenter = impactCenter(hero, horizontal);

        swingHands(hero, impactCenter);

        if (!PracticeManager.isWithinPracticeBounds(hero, impactCenter)) return;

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
                            .direction(horizontal)
                            .pitch(angle)
                            .execute();
                })
                .check();
    }

    /** Starts the downswing of the hands, with the slam's sound and visual at {@code impact}. */
    protected final void swingHands(Hero hero, Location impact) {
        slamElapsedTicks = 0;
        updateHandsSlamArc(hero, 0.33);
        dunkSound.play(impact, hero.getController());
        dunkVisual.play(impact, horizontalAim(hero), hero.getSkin().getId());
    }

    /** Shows the slam's hit sphere where it would land now, so it follows his aim through the windup. */
    protected void drawTelegraph(Hero hero) {
        Vector horizontal = horizontalAim(hero);
        playTelegraph(hero, impactCenter(hero, horizontal), radius);
    }

    protected final void playTelegraph(Hero hero, Location center, double telegraphRadius) {
        if (!PracticeManager.isWithinPracticeBounds(hero, center)) return;
        telegraphVisual.play(center, horizontalAim(hero), telegraphRadius, hero.getSkin().getId());
    }

    protected static Vector horizontalAim(Hero hero) {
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

    private void spawnHands(Hero hero) {
        clearHands();
        if (hero.getController() == null) return;
        ItemStack handItem = resolveHandItem(hero);
        Vector side = rightVector(horizontalAim(hero)).multiply(HAND_SIDE_SPREAD);
        Location overhead = hero.getController().getEyeLocation().add(0, 0.7, 0);
        leftHand = spawnHand(overhead.clone().subtract(side), handItem);
        rightHand = spawnHand(overhead.clone().add(side), handItem);
    }

    private static ItemDisplay spawnHand(Location location, ItemStack handItem) {
        return ItemDisplayBuilder.create(location)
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

    /** Holds the hands above his head, {@code progress} of the way up to the top of the raise. */
    protected final void updateHandsOverhead(Hero hero, double progress) {
        double y = 1.9 + 0.55 * progress; // rises overhead to ~2.45 above feet
        double fwd = 0.25 + 0.30 * progress;
        double spread = HAND_SIDE_SPREAD * (1.0 - 0.35 * progress);
        Vector dir = horizontalAim(hero).multiply(0.35).add(new Vector(0, 1.0, 0)).normalize();
        placeHands(hero, fwd, spread, y, dir);
    }

    /** Pulls both hands smoothly from overhead (~2.45) down to knee level (~0.45) in front of Mr. Monster. */
    private void updateHandsSlamArc(Hero hero, double swingT) {
        double y = 2.45 - 2.00 * swingT;       // overhead (2.45) -> knees (0.45)
        double fwd = 0.55 + 0.45 * Math.sin(swingT * Math.PI * 0.75); // sweeps slightly out then down to knees
        Vector dir = horizontalAim(hero).multiply(0.45).add(new Vector(0, 1.0 - 2.0 * swingT, 0)).normalize();
        placeHands(hero, fwd, 0.36, y, dir);
    }

    private void placeHands(Hero hero, double forward, double spread, double y, Vector direction) {
        if (leftHand == null || rightHand == null || hero.getController() == null) return;
        Vector horiz = horizontalAim(hero);
        Vector side = rightVector(horiz).multiply(spread);
        Location middle = hero.getController().getLocation().add(horiz.clone().multiply(forward)).add(0, y, 0);
        if (!leftHand.isDead()) AbstractDisplayBuilder.follow(leftHand, middle.clone().subtract(side), direction, 0.0);
        if (!rightHand.isDead()) AbstractDisplayBuilder.follow(rightHand, middle.clone().add(side), direction, 0.0);
    }

    protected final void clearHands() {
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

    @Override
    public void onDeath(Hero hero) {
        super.onDeath(hero);
        endStall();
        clearHands();
    }

    @Override
    public void onOwnerLost(Hero hero) {
        super.onOwnerLost(hero);
        endStall();
        clearHands();
    }
}
