package me.stolyy.heroes.ability.kit.redpool;

import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.game.GameManager;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.mechanics.StatusEffects;
import me.stolyy.heroes.physics.BodyPath;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.physics.WallDetection;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import me.stolyy.heroes.vfx.effect.VisualEffect;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Pose;
import org.bukkit.util.Vector;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Final Draw (SMASH, {@code type: finaldraw}), a giant {@link QuickDraw}. Redpool crouches for {@code windup} while
 * the line he is about to cut shows on the ground. It follows his aim until {@code aim_lock} seconds before he goes.
 * Then he crosses up to {@code range} blocks at once, over low ledges but not through walls, and {@code cut_delay}
 * later, as he sheathes the katana, everyone who was on the line is cut wherever they are by then.
 * <p>
 * The cut always runs the whole line, but he stops at the last point with a floor within {@code landing_depth}
 * blocks, so the line can reach past a ledge without throwing him off it. A stun during the crouch interrupts him
 * and he keeps the ult.
 */
public class FinalDraw extends BaseAbility {
    private static final double CENTER_HEIGHT = BodyPath.HEIGHT / 2;
    private static final double LINE_SPACING = 1.0;
    private static final double LANDING_SEARCH_STEP = 0.5;

    private final double range;
    private final double verticalKnockback;
    private final int aimLockTicks;
    private final int cutDelayTicks;
    private final double landingDepth;
    private final double crouchSpeed;
    private final int lineInterval;
    private final VisualEffect lineVisual;
    private final VisualEffect lockedLineVisual;
    private final SoundEffect lockSound;
    private final SoundEffect dashSound;
    private final VisualEffect slashVisual;
    private final VisualEffect markVisual;
    private final SoundEffect sheatheSound;
    private final SoundEffect hitSound;
    private final VisualEffect hitVisual;

    private final Map<UUID, LivingEntity> marked = new LinkedHashMap<>();
    private Vector aim;
    private Vector cutDirection;
    private int crouchLeft;
    private int cutIn;
    private boolean crouching;

    public FinalDraw(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.range = Configs.requireDouble(this.config, "range");
        this.verticalKnockback = Configs.requireDouble(this.config, "vertical_knockback");
        this.aimLockTicks = ticks("aim_lock");
        this.cutDelayTicks = Math.max(1, ticks("cut_delay"));
        this.landingDepth = Configs.requireDouble(this.config, "landing_depth");
        this.crouchSpeed = Configs.requireDouble(this.config, "crouch_speed_mult");
        this.lineInterval = Configs.requireInt(this.config, "visuals.line_interval_ticks");
        if (lineInterval < 1) throw new IllegalStateException("Final Draw line_interval_ticks must be >= 1, got " + lineInterval);
        this.lineVisual = VisualEffect.optional(this.config, "visuals.line_visual");
        this.lockedLineVisual = VisualEffect.optional(this.config, "visuals.locked_line_visual");
        this.lockSound = SoundEffect.optional(this.config, "visuals.lock_sound");
        this.dashSound = SoundEffect.optional(this.config, "visuals.dash_sound");
        this.slashVisual = VisualEffect.optional(this.config, "visuals.slash_visual");
        this.markVisual = VisualEffect.optional(this.config, "visuals.mark_visual");
        this.sheatheSound = SoundEffect.optional(this.config, "visuals.sheathe_sound");
        this.hitSound = SoundEffect.optional(this.config, "visuals.hit_sound");
        this.hitVisual = VisualEffect.optional(this.config, "visuals.hit_visual");
    }

    private int ticks(String key) {
        return (int) Math.round(Configs.requireDouble(this.config, key) * Heroes.TICKS_PER_SECOND);
    }

    static boolean isDrawing(Hero hero) {
        return hero.findAbility(FinalDraw.class).map(draw -> draw.isWindingUp() || draw.cutIn > 0).orElse(false);
    }

    @Override
    protected boolean canUse(Hero hero) {
        return cutIn == 0 && !QuickDraw.isBusy(hero);
    }

    @Override
    protected void onWindupStart(Hero hero) {
        super.onWindupStart(hero);
        Controller controller = hero.getController();
        crouching = true;
        controller.getEntity().setPose(Pose.SNEAKING, true);
        hero.getAttributes().addSpeedMultiplier(controller, this, crouchSpeed);
        crouchLeft = (int) Math.ceil(windupMs / (double) Heroes.MS_PER_TICK);
        aim = look(hero);
    }

    private static Vector look(Hero hero) {
        return hero.getController().getLocation().getDirection().normalize();
    }

    private static boolean interrupted(Hero hero) {
        return hero.status().blocks(StatusEffects.Restriction.MOVE)
                || hero.status().blocks(StatusEffects.Restriction.ABILITIES);
    }

    @Override
    protected void onTick(Hero hero) {
        if (isWindingUp()) crouch(hero);
        else if (cutIn > 0) sheathe(hero);
    }

    private void crouch(Hero hero) {
        if (interrupted(hero)) {
            cancelWindup();
            standUp(hero);
            return;
        }
        crouchLeft--;
        if (crouchLeft >= aimLockTicks) aim = look(hero);
        if (crouchLeft == aimLockTicks) lockSound.play(hero.getController().getLocation(), hero.getController());
        if (crouchLeft % lineInterval != 0) return;
        BodyPath path = plan(hero);
        World world = hero.getController().getLocation().getWorld();
        VisualEffect line = crouchLeft > aimLockTicks ? lineVisual : lockedLineVisual;
        for (double at = LINE_SPACING; at <= path.length(); at += LINE_SPACING) {
            line.play(feet(path.at(at), world), aim, hero.getSkin().getId());
        }
    }

    private BodyPath plan(Hero hero) {
        Location center = hero.getController().getLocation().add(0, CENTER_HEIGHT, 0);
        return BodyPath.along(center.getWorld(), center.toVector(), aim,
                PracticeManager.clampPracticeRange(hero, center, aim, range));
    }

    private static Location feet(Vector center, World world) {
        return center.toLocation(world).subtract(0, CENTER_HEIGHT, 0);
    }

    @Override
    public void perform(Hero hero) {
        standUp(hero);
        // Stunned on the very tick he would have gone: same as during the crouch.
        if (interrupted(hero)) {
            cooldown.forceReady();
            return;
        }
        Controller controller = hero.getController();
        Location from = controller.getLocation();
        World world = from.getWorld();
        BodyPath path = plan(hero);
        mark(hero, path, world);

        for (double at = 0; at <= path.length(); at += LINE_SPACING) {
            slashVisual.play(path.at(at).toLocation(world), aim, hero.getSkin().getId());
        }
        dashSound.play(from, controller);
        Location landing = landing(path, world);
        landing.setYaw(from.getYaw());
        landing.setPitch(from.getPitch());
        controller.getEntity().swingMainHand();
        WallDetection.safeTeleport(controller, landing);
        controller.setVelocity(new Vector());
        dashSound.play(landing, controller);
        cutDirection = aim.clone();
        cutIn = cutDelayTicks;
    }

    private void mark(Hero hero, BodyPath path, World world) {
        marked.clear();
        LivingEntity self = hero.getController().getEntity();
        for (double at = 0; at < path.length(); at += LINE_SPACING) {
            for (LivingEntity victim : Hitbox.sweptSphere(path.at(at).toLocation(world),
                            path.at(at + LINE_SPACING).toLocation(world), radius)
                    .exclude(self)
                    .excludeTeammates(self)
                    .checkWalls(true)
                    .filter(v -> PracticeManager.isWithinPracticeBounds(hero, v.getLocation()))
                    .get()) {
                marked.put(victim.getUniqueId(), victim);
            }
        }
    }

    private Location landing(BodyPath path, World world) {
        for (double at = path.length(); at > 0; at -= LANDING_SEARCH_STEP) {
            Location feet = feet(path.at(at), world);
            if (WallDetection.hasFloorBelow(feet, landingDepth)) return feet;
        }
        return feet(path.end(), world);
    }

    private void sheathe(Hero hero) {
        cutIn--;
        for (LivingEntity victim : marked.values()) {
            if (victim.isValid()) markVisual.play(victim.getEyeLocation(), cutDirection, hero.getSkin().getId());
        }
        if (cutIn > 0) return;

        Controller controller = hero.getController();
        sheatheSound.play(controller.getLocation(), controller);
        List<LivingEntity> victims = List.copyOf(marked.values());
        marked.clear();
        for (LivingEntity victim : victims) {
            if (!victim.isValid() || !Hitbox.isAlive(victim) || !GameManager.canTarget(controller.getEntity(), victim)) continue;
            hitSound.play(victim.getEyeLocation(), controller);
            hitVisual.play(victim.getEyeLocation(), cutDirection, hero.getSkin().getId());
            hit(hero, victim)
                    .damage(damage)
                    .knockback(knockback)
                    .verticalKnockback(verticalKnockback)
                    .direction(cutDirection)
                    .execute();
        }
    }

    private void standUp(Hero hero) {
        if (!crouching) return;
        crouching = false;
        Controller controller = hero.getController();
        if (controller == null) return;
        hero.getAttributes().removeSpeedModifier(controller, this);
        if (controller.getEntity() != null) controller.getEntity().setPose(Pose.STANDING, false);
    }

    private void clear(Hero hero) {
        standUp(hero);
        marked.clear();
        cutIn = 0;
    }

    @Override
    public void onDeath(Hero hero) {
        super.onDeath(hero);
        clear(hero);
    }

    @Override
    public void onOwnerLost(Hero hero) {
        super.onOwnerLost(hero);
        clear(hero);
    }
}
