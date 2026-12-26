package me.stolyy.heroes.ability.template;

import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.ability.Ability;
import me.stolyy.heroes.game.GameManager;
import me.stolyy.heroes.game.PracticeArena;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.physics.WallDetection;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.effect.AbstractDisplayBuilder;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import me.stolyy.heroes.vfx.effect.VisualEffect;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * Meteors an ability calls down from a {@code meteor:} block: a warning on the spot, a purely visual
 * fall, then the {@code explosion:}. They ignore barriers, land on roofs and never land outside the
 * map or the practice arena. The owning ability forwards {@link #tick()} every tick, dormant ones
 * included, and {@link #clear()} from {@code onOwnerLost}.
 */
public final class Meteors {
    private static final double COLUMN_BACKOFF = 0.25;
    /** Keeps a spot snapped to the ground on top of the block when the ray's hit point rounds down into it. */
    private static final double GROUND_GAP = 0.05;
    private static final Vector DOWN = new Vector(0, -1, 0);

    private final Aoe explosion;
    private final int delayTicks;
    private final int fallTicks;
    private final double roofScanHeight;
    private final double fallHeight;
    private final double warningRadius;
    private final double groundSnap;
    private final SoundEffect fallSound;
    private final VisualEffect warningVisual;
    private final int warningIntervalTicks;
    private final VisualEffect meteorVisual;
    private final VisualEffect trailVisual;

    private final List<Falling> falling = new ArrayList<>();

    /**
     * @param fallHeight    blocks above the landing spot where the falling meteor appears
     * @param warningRadius radius of {@code warning_visual}; negative keeps the visual's own
     * @param groundSnap    a target this close above the ground is moved down onto it; 0 = never
     */
    public Meteors(ConfigurationSection section, Ability source,
                   double fallHeight, double warningRadius, double groundSnap) {
        this.delayTicks = Configs.requireInt(section, "delay_ticks");
        this.fallTicks = Configs.requireInt(section, "fall_ticks");
        this.roofScanHeight = Configs.requireDouble(section, "spawn_height");
        if (delayTicks <= 0) {
            throw new IllegalStateException(source.getName() + " meteor.delay_ticks must be > 0, got " + delayTicks);
        }
        if (fallTicks <= 0 || fallTicks > delayTicks) {
            throw new IllegalStateException(source.getName() + " meteor.fall_ticks must be in [1, delay_ticks], got "
                    + fallTicks + " (delay_ticks=" + delayTicks + ")");
        }
        this.fallHeight = fallHeight;
        this.warningRadius = warningRadius;
        this.groundSnap = groundSnap;
        this.fallSound = SoundEffect.optional(section, "fall_sound");
        this.warningVisual = VisualEffect.optional(section, "warning_visual");
        this.warningIntervalTicks = section.isConfigurationSection("warning_visual")
                ? Configs.requireInt(section, "warning_interval_ticks")
                : 0;
        this.meteorVisual = VisualEffect.optional(section, "meteor_visual");
        this.trailVisual = VisualEffect.optional(section, "trail_visual");
        this.explosion = new Aoe(Configs.requireSection(section, "explosion"), source);
    }

    /** Meteors whose warning is always exactly as wide as their blast, falling from their own {@code fall_height}. */
    public static Meteors withBlastSizedWarning(ConfigurationSection section, Ability source, double groundSnap) {
        return new Meteors(section, source,
                Configs.requireDouble(section, "fall_height"),
                Configs.requireDouble(section, "explosion.radius"),
                groundSnap);
    }

    /** False in the map's outer wall and beyond, and outside the practice arena. */
    public static boolean canLandAt(Hero hero, Location location) {
        return !GameManager.isOutsideInnerBounds(hero, location)
                && PracticeManager.isWithinPracticeBounds(hero, location);
    }

    public boolean hasStatus() {
        return explosion.hasStatus();
    }

    /**
     * Calls a meteor to {@code target}, or onto the roof above it. Does nothing where
     * {@link #canLandAt} is false.
     *
     * @param trajectory the way the shot that picked the spot was travelling. The column is taken
     *                   slightly back along it, so a wall hit uses the open air in front of the wall.
     */
    public void callDown(Hero hero, Location target, @Nullable Vector trajectory) {
        if (!canLandAt(hero, target)) return;
        Location base = target.clone();
        if (trajectory != null && trajectory.lengthSquared() > 1e-6) {
            base.subtract(trajectory.clone().normalize().multiply(COLUMN_BACKOFF));
        }
        snapToGround(base);
        Double roof = highestSolidTop(hero, base, base.getY() + roofScanHeight, base.getY());
        if (roof != null) base.setY(roof);
        dropOn(hero, base);
    }

    /** Starts a meteor for exactly {@code landing}. */
    public void dropOn(Hero hero, Location landing) {
        double topY = Math.min(landing.getWorld().getMaxHeight() - 1.0, landing.getY() + fallHeight);
        Location from = landing.clone();
        from.setY(Math.max(landing.getY() + 1.0, topY));
        falling.add(new Falling(hero, from, landing.clone()));
    }

    /**
     * The highest place a meteor falling through {@code column} would land, looking from
     * {@code spawn_height} above it all the way down, or null when there is nothing to land on or it
     * is out of bounds.
     */
    public @Nullable Location highestLanding(Hero hero, Location column) {
        BoundingBox inner = GameManager.innerBoundariesOf(hero);
        double bottom = inner != null ? inner.getMinY() : column.getWorld().getMinHeight();
        Double top = highestSolidTop(hero, column, column.getY() + roofScanHeight, bottom);
        if (top == null) return null;
        Location landing = column.clone();
        landing.setY(top);
        return canLandAt(hero, landing) ? landing : null;
    }

    private void snapToGround(Location base) {
        if (groundSnap <= 0) return;
        RayTraceResult floor = WallDetection.rayTraceBlock(base, DOWN, groundSnap);
        if (floor != null && floor.getHitBlock().getType() != Material.BARRIER) {
            base.setY(floor.getHitPosition().getY() + GROUND_GAP);
        }
    }

    /**
     * Top of the highest solid block in {@code column} between the two heights, ignoring barriers and
     * passable blocks. The start is capped at the map's inner box, or the practice arena, so an outer
     * ceiling is never treated as a roof.
     */
    private static @Nullable Double highestSolidTop(Hero hero, Location column, double fromY, double toY) {
        World world = column.getWorld();
        double cap = world.getMaxHeight() - 1.0;
        BoundingBox inner = GameManager.innerBoundariesOf(hero);
        if (inner != null) cap = Math.min(cap, inner.getMaxY());
        PracticeArena arena = PracticeManager.practiceArenaOf(hero);
        if (arena != null) cap = Math.min(cap, arena.maxY() - 1.0);

        int bottom = (int) Math.ceil(toY);
        for (int y = (int) Math.floor(Math.min(cap, fromY)); y >= bottom; y--) {
            Block block = world.getBlockAt(column.getBlockX(), y, column.getBlockZ());
            if (block.getType() != Material.BARRIER && block.isSolid() && !block.isPassable()) return y + 1.0;
        }
        return null;
    }

    public void tick() {
        // A snapshot, because a landing that wins the match clears the list in the middle of the loop;
        // the check stops the ones that were just cleared from drawing or exploding.
        for (Falling meteor : List.copyOf(falling)) {
            if (falling.contains(meteor) && meteor.tick()) falling.remove(meteor);
        }
    }

    /** Removes every meteor on its way without letting it land. */
    public void clear() {
        falling.forEach(Falling::remove);
        falling.clear();
    }

    private final class Falling {
        private final Hero hero;
        private final Location from;
        private final Location landing;
        private int ticksRemaining = delayTicks;
        private int warningTick = 0;
        private boolean fallStarted = false;
        private @Nullable ItemDisplay display;

        Falling(Hero hero, Location from, Location landing) {
            this.hero = hero;
            this.from = from;
            this.landing = landing;
        }

        boolean tick() {
            ticksRemaining--;
            if (warningIntervalTicks > 0 && warningTick++ % warningIntervalTicks == 0) {
                warningVisual.play(landing, DOWN, warningRadius, hero.getSkin().getId());
            }
            if (ticksRemaining <= fallTicks) {
                if (!fallStarted) {
                    fallStarted = true;
                    fallSound.play(landing, hero.getController());
                }
                double fallen = 1.0 - (double) ticksRemaining / fallTicks;
                drawAt(from.clone().add(landing.toVector().subtract(from.toVector()).multiply(fallen)));
            }
            if (ticksRemaining > 0) return false;

            showLastFrame();
            explosion.detonate(landing, DOWN, hero, null, 0.0, 0.0);
            return true;
        }

        private void drawAt(Location at) {
            String skinId = hero.getSkin().getId();
            if (display == null) {
                display = meteorVisual.spawnDisplay(at, skinId);
                if (display != null) AbstractDisplayBuilder.orient(display, DOWN, meteorVisual.modelBackOffset());
                else meteorVisual.play(at, DOWN, skinId);
            } else if (!display.isDead()) {
                AbstractDisplayBuilder.follow(display, at, DOWN, meteorVisual.modelBackOffset());
            }
            trailVisual.play(at, DOWN, skinId);
        }

        private void showLastFrame() {
            if (display == null || display.isDead()) return;
            AbstractDisplayBuilder.follow(display, landing, DOWN, meteorVisual.modelBackOffset());
            Bukkit.getScheduler().runTaskLater(Heroes.getInstance(), display::remove, 2L);
            display = null;
        }

        void remove() {
            if (display != null && !display.isDead()) display.remove();
            display = null;
        }
    }
}
