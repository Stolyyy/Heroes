package me.stolyy.heroes.ability.template;

import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.ability.Ability;
import me.stolyy.heroes.game.GameManager;
import me.stolyy.heroes.game.PracticeArena;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.effect.AbstractDisplayBuilder;
import me.stolyy.heroes.vfx.effect.PlayContext;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import me.stolyy.heroes.vfx.effect.VisualEffect;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Meteors an ability calls down from a {@code meteor:} block: a warning on the spot, always exactly as
 * wide as the blast, a purely visual fall, then the {@code explosion:}. With {@code own_warning_visual:} the
 * caster and their teammates see that warning instead of the one enemies see. They ignore barriers, land on
 * roofs and never land outside the map or the practice arena. The owning ability forwards
 * {@link #tick()} every tick, dormant ones included, and {@link #clear()} from {@code onOwnerLost}.
 */
public final class Meteors {
    private static final Vector DOWN = new Vector(0, -1, 0);

    private final Aoe explosion;
    private final int delayTicks;
    private final int fallTicks;
    private final double roofScanHeight;
    private final double fallHeight;
    private final double warningRadius;
    private final SoundEffect fallSound;
    private final VisualEffect warningVisual;
    private final VisualEffect ownWarningVisual;
    private final int warningIntervalTicks;
    private final VisualEffect meteorVisual;
    private final VisualEffect trailVisual;

    private final List<Falling> falling = new ArrayList<>();

    public Meteors(ConfigurationSection section, Ability source) {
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
        this.fallHeight = Configs.requireDouble(section, "fall_height");
        this.warningRadius = Configs.requireDouble(section, "explosion.radius");
        this.fallSound = SoundEffect.optional(section, "fall_sound");
        this.warningVisual = VisualEffect.optional(section, "warning_visual");
        this.ownWarningVisual = section.isConfigurationSection("own_warning_visual")
                ? VisualEffect.optional(section, "own_warning_visual")
                : warningVisual;
        if (ownWarningVisual != warningVisual && (ownWarningVisual.hasItemDisplay() || warningVisual.hasItemDisplay())) {
            throw new IllegalArgumentException(source.getName()
                    + " meteor warnings are shown per viewer, so they can only use particles");
        }
        this.warningIntervalTicks = section.isConfigurationSection("warning_visual")
                ? Configs.requireInt(section, "warning_interval_ticks")
                : 0;
        this.meteorVisual = VisualEffect.optional(section, "meteor_visual");
        this.trailVisual = VisualEffect.optional(section, "trail_visual");
        this.explosion = new Aoe(Configs.requireSection(section, "explosion"), source);
    }

    /** False in the map's outer wall and beyond, and outside the practice arena. */
    private static boolean canLandAt(Hero hero, Location location) {
        return !GameManager.isOutsideInnerBounds(hero, location)
                && PracticeManager.isWithinPracticeBounds(hero, location);
    }

    public boolean hasStatus() {
        return explosion.hasStatus();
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
                showWarning();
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

        private void showWarning() {
            PlayContext ring = PlayContext.sized(landing, DOWN, warningRadius, hero.getSkin().getId());
            if (ownWarningVisual == warningVisual) {
                warningVisual.play(ring);
                return;
            }
            Map<Boolean, List<Player>> bySide = landing.getWorld().getPlayers().stream()
                    .collect(Collectors.partitioningBy(player -> GameManager.isOnSideOf(hero, player)));
            ownWarningVisual.play(ring.seenBy(bySide.get(true)));
            warningVisual.play(ring.seenBy(bySide.get(false)));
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
