package me.stolyy.heroes.ability.kit.charkole;

import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.ability.template.ShotLandings;
import me.stolyy.heroes.ability.template.ShotSource;
import me.stolyy.heroes.game.GameManager;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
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
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * Charkole primary ({@code type: flamelash}): a whip of flame that leaves his hand, bows out to one
 * side and cracks at the point he aimed at, switching sides every cast. The path is worked out and
 * cut at the first wall when he casts; the whole stretch from his hand to the tip is tested every
 * tick and hits each enemy once, along his aim.
 */
public class FlameLash extends BaseAbility implements ShotSource {
    /** Blocks between two points of the stored path, short enough that the bends stay smooth. */
    private static final double PATH_STEP = 0.75;
    private static final double WALL_GAP = 0.05;
    private static final Vector UP = new Vector(0, 1, 0);

    private final double range;
    private final int travelTicks;
    private final int minTravelTicks;
    private final double tipAcceleration;
    private final double bow;
    private final boolean aimAtEnemies;
    private final double aimRadius;
    private final double handRight;
    private final double handDown;
    private final double handForward;

    private final double spacing;
    private final double tipLength;
    private final double ripple;
    private final double rippleWaves;
    private final double rippleSpeedDeg;
    private final SoundEffect fireSound;
    private final SoundEffect hitSound;
    private final SoundEffect crackSound;
    private final VisualEffect lashVisual;
    private final VisualEffect tipVisual;
    private final VisualEffect crackVisual;
    private final VisualEffect hitVisual;

    private final ShotLandings landings = new ShotLandings();
    private boolean bowsRight = true;
    private @Nullable Lash lash;

    public FlameLash(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.range = Configs.requireDouble(this.config, "range");
        this.travelTicks = Configs.requireInt(this.config, "travel_ticks");
        this.minTravelTicks = Configs.requireInt(this.config, "min_travel_ticks");
        this.tipAcceleration = Configs.requireDouble(this.config, "tip_acceleration");
        this.bow = Configs.requireDouble(this.config, "bow");
        this.aimAtEnemies = Configs.requireBoolean(this.config, "aim_at_enemies");
        this.aimRadius = Configs.requireDouble(this.config, "aim_radius");
        this.handRight = Configs.requireDouble(this.config, "hand.right");
        this.handDown = Configs.requireDouble(this.config, "hand.down");
        this.handForward = Configs.requireDouble(this.config, "hand.forward");
        if (range <= 0 || travelTicks <= 0 || minTravelTicks <= 0 || tipAcceleration <= 0) {
            throw new IllegalArgumentException("FlameLash range, travel_ticks, min_travel_ticks and tip_acceleration "
                    + "must be > 0, got " + range + ", " + travelTicks + ", " + minTravelTicks + ", " + tipAcceleration);
        }

        this.spacing = Configs.requireDouble(this.config, "visuals.spacing");
        if (spacing <= 0) throw new IllegalArgumentException("FlameLash visuals.spacing must be > 0, got " + spacing);
        this.tipLength = Configs.requireDouble(this.config, "visuals.tip_length");
        this.ripple = Configs.requireDouble(this.config, "visuals.ripple");
        this.rippleWaves = Configs.requireDouble(this.config, "visuals.ripple_waves");
        this.rippleSpeedDeg = Configs.requireDouble(this.config, "visuals.ripple_speed_deg");
        this.fireSound = SoundEffect.optional(this.config, "visuals.fire_sound");
        this.hitSound = SoundEffect.optional(this.config, "visuals.hit_sound");
        this.crackSound = SoundEffect.optional(this.config, "visuals.crack_sound");
        this.lashVisual = VisualEffect.optional(this.config, "visuals.lash_visual");
        this.tipVisual = VisualEffect.optional(this.config, "visuals.tip_visual");
        this.crackVisual = VisualEffect.optional(this.config, "visuals.crack_visual");
        this.hitVisual = VisualEffect.optional(this.config, "visuals.hit_visual");
    }

    /** Reports one landing per cast: the first enemy hit, otherwise the point where the lash ends. */
    @Override
    public ShotLandings landings() { return landings; }

    @Override
    public boolean piercesWalls() { return false; }

    @Override
    protected boolean canUse(Hero hero) { return lash == null; }

    @Override
    public void perform(Hero hero) {
        Location eye = hero.getController().getEyeLocation();
        fireSound.play(eye, hero.getController());
        lash = new Lash(hero, eye);
        bowsRight = !bowsRight;
    }

    @Override
    protected void onTick(Hero hero) {
        if (lash != null) lash.tick();
    }

    @Override
    public void onDeath(Hero hero) {
        super.onDeath(hero);
        lash = null;
    }

    @Override
    public void onOwnerLost(Hero hero) {
        super.onOwnerLost(hero);
        lash = null;
    }

    /** Horizontal and to his right, whichever way he looks: unlike a cross product it exists straight up and down too. */
    private static Vector rightOf(Location eye) {
        double yaw = Math.toRadians(eye.getYaw());
        return new Vector(-Math.cos(yaw), 0, -Math.sin(yaw));
    }

    /** Where the lash leaves his hand, or his eyes when a wall is in the way. */
    private Vector handOf(Location eye) {
        Vector toHand = eye.getDirection().multiply(handForward)
                .add(rightOf(eye).multiply(handRight))
                .subtract(new Vector(0, handDown, 0));
        double distance = toHand.length();
        if (distance < 1e-6 || WallDetection.rayTraceBlock(eye, toHand, distance) != null) return eye.toVector();
        return eye.toVector().add(toHand);
    }

    private double reachAlongAim(Hero hero, Location eye, Vector aim) {
        double reach = PracticeManager.clampPracticeRange(hero, eye, aim, range);
        if (reach <= 0) return 0;
        RayTraceResult wall = WallDetection.rayTraceBlock(eye, aim, reach);
        if (wall != null) reach = Math.max(0, wall.getHitPosition().distance(eye.toVector()) - WALL_GAP);
        if (!aimAtEnemies) return reach;

        LivingEntity self = hero.getController().getEntity();
        RayTraceResult target = eye.getWorld().rayTraceEntities(eye, aim, reach, aimRadius,
                e -> e instanceof LivingEntity enemy && !enemy.equals(self)
                        && GameManager.canTarget(self, enemy) && Hitbox.isAlive(enemy)
                        && PracticeManager.isWithinPracticeBounds(hero, enemy.getLocation()));
        if (target == null) return reach;
        // As far along the aim as the enemy's middle, but still on the aim line: no sideways aim assist.
        double depth = target.getHitEntity().getBoundingBox().getCenter().subtract(eye.toVector()).dot(aim);
        return Math.clamp(depth, 0, reach);
    }

    private final class Lash {
        private final Hero hero;
        private final World world;
        private final Vector aim;
        private final Vector hand;
        /** The locked path from the hand to where the lash ends. */
        private final List<Vector> path = new ArrayList<>();
        private final int totalTicks;
        private final Hitbox hitbox;
        private final List<ShotLandings.Listener> landingListeners = landings.snapshot();
        private boolean landed = false;
        private int elapsed = 0;

        Lash(Hero hero, Location eye) {
            this.hero = hero;
            this.world = eye.getWorld();
            this.aim = eye.getDirection();
            this.hand = handOf(eye);
            double reach = reachAlongAim(hero, eye, aim);
            double uncut = layPath(eye.toVector().add(aim.clone().multiply(reach)),
                    rightOf(eye).multiply(bowsRight ? 1 : -1), bow * reach / range);
            this.totalTicks = Math.max(minTravelTicks, (int) Math.ceil(travelTicks * reach / range * uncut));

            LivingEntity self = hero.getController().getEntity();
            this.hitbox = Hitbox.cylinder(eye, aim, radius, PATH_STEP)
                    .exclude(self)
                    .excludeTeammates(self)
                    .filter(victim -> PracticeManager.isWithinPracticeBounds(hero, victim.getLocation()))
                    .attackDamage(damage)
                    .trackHits()
                    .onHit(this::onHit);
        }

        /** Fills {@link #path} up to the first wall and returns the fraction of the full curve that is left. */
        private double layPath(Vector end, Vector side, double bowOut) {
            Vector line = end.clone().subtract(hand);
            int steps = Math.max(1, (int) Math.ceil((line.length() + bowOut) / PATH_STEP));
            path.add(hand);
            for (int i = 1; i <= steps; i++) {
                double t = (double) i / steps;
                Vector next = hand.clone()
                        .add(line.clone().multiply(t))
                        .add(side.clone().multiply(bowOut * Math.sin(Math.PI * t)));
                Vector previous = path.getLast();
                Vector step = next.clone().subtract(previous);
                double length = step.length();
                if (length < 1e-6) continue;
                RayTraceResult wall = WallDetection.rayTraceBlock(previous.toLocation(world), step, length);
                if (wall != null) {
                    double open = wall.getHitPosition().distance(previous) - WALL_GAP;
                    if (open > 1e-6) path.add(previous.clone().add(step.multiply(open / length)));
                    return t;
                }
                path.add(next);
            }
            return 1.0;
        }

        void tick() {
            elapsed++;
            boolean arrived = elapsed >= totalTicks;
            // The tip speeds up towards the end, the way a whip does before it cracks.
            double tip = (path.size() - 1) * (arrived ? 1.0 : Math.pow((double) elapsed / totalTicks, tipAcceleration));

            hitAlong(tip);
            if (lash != this) return; // one of those hits ended the match
            draw(tip);
            if (!arrived) return;

            Location end = path.getLast().toLocation(world);
            crackSound.play(end, hero.getController());
            crackVisual.play(end, aim, hero.getSkin().getId());
            land(end);
            lash = null;
        }

        private void hitAlong(double tip) {
            for (int i = 0; i < tip; i++) {
                Vector from = path.get(i);
                Vector step = pointAt(Math.min(i + 1, tip)).subtract(from);
                double length = step.length();
                if (length < 1e-6) continue;
                hitbox.moveTo(from.toLocation(world)).reorient(step).resize(length).check();
                if (lash != this) return;
            }
        }

        private void onHit(LivingEntity victim) {
            hitSound.play(victim.getEyeLocation(), hero.getController());
            hitVisual.play(victim.getEyeLocation());
            Location at = victim.getLocation();
            hit(hero, victim)
                    .damage(calcDamage(hero, victim))
                    .knockback(calcKnockback(hero, victim))
                    .direction(aim.clone())
                    .execute();
            if (lash == this) land(at);
        }

        private void land(Location at) {
            if (landed) return;
            landed = true;
            for (ShotLandings.Listener listener : landingListeners) {
                listener.onLanding(hero, at.clone(), aim.clone());
            }
        }

        /** The point {@code index} steps along the path; fractions fall between two stored points. */
        private Vector pointAt(double index) {
            int whole = Math.min((int) index, path.size() - 1);
            if (whole == path.size() - 1) return path.getLast().clone();
            Vector from = path.get(whole);
            return from.clone().add(path.get(whole + 1).clone().subtract(from).multiply(index - whole));
        }

        /**
         * One unbroken line from his hand to the tip. The near end follows his hand while he moves, and a
         * ripple runs along the middle; both are drawing only, the hits stay on the locked path.
         */
        private void draw(double tip) {
            String skinId = hero.getSkin().getId();
            Vector drift = handOf(hero.getController().getEyeLocation()).subtract(hand);
            Vector previous = null;
            double drawn = 0;
            double total = 0;
            for (int i = 0; i < tip; i++) total += pointAt(Math.min(i + 1, tip)).distance(path.get(i));

            for (int i = 0; i < tip; i++) {
                Vector from = path.get(i);
                Vector step = pointAt(Math.min(i + 1, tip)).subtract(from);
                double length = step.length();
                if (length < 1e-6) continue;
                Vector heading = step.clone().multiply(1 / length);
                for (double d = previous == null ? 0 : spacing - drawn % spacing; d <= length; d += spacing) {
                    double along = (drawn + d) / total;
                    double wave = Math.sin(2 * Math.PI * rippleWaves * along - Math.toRadians(rippleSpeedDeg * elapsed));
                    Vector point = from.clone().add(heading.clone().multiply(d))
                            .add(drift.clone().multiply((1 - along) * (1 - along)))
                            .add(UP.clone().multiply(ripple * wave * Math.sin(Math.PI * along)));
                    Location at = point.toLocation(world);
                    if (!PracticeManager.isWithinPracticeBounds(hero, at)) continue;
                    lashVisual.play(at, heading, skinId);
                    if (total - drawn - d <= tipLength) tipVisual.play(at, heading, skinId);
                }
                drawn += length;
                previous = from;
            }
        }
    }
}
