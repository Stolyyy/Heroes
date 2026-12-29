package me.stolyy.heroes.ability.kit.charkole;

import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.ability.template.Aoe;
import me.stolyy.heroes.ability.template.Projectile;
import me.stolyy.heroes.game.GameManager;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.mechanics.StatusEffects;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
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
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * Charkole's ultimate ({@code type: blastfurnace}): fires a wound-up flame arrow that detonates a
 * slowing initial explosion on hit and calls down a purely visual falling meteor onto the column's
 * roof (or impact spot if open sky) for a heavy landing blast. Impacts outside the map's inner box
 * or arrows expiring in the void fizzle silently.
 */
public class BlastFurnace extends Projectile {
    private static final double COLUMN_BACKOFF = 0.25;
    private static final Vector DOWN = new Vector(0, -1, 0);

    private final @Nullable Aoe initialExplosion;
    private final Aoe meteorExplosion;
    private final int meteorDelayTicks;
    private final int meteorFallTicks;
    private final double meteorSpawnHeight;
    private final SoundEffect meteorFallSound;
    private final VisualEffect meteorWarningVisual;
    private final int meteorWarningIntervalTicks;
    private final VisualEffect meteorVisual;
    private final VisualEffect meteorTrailVisual;

    private final List<PendingMeteor> activeMeteors = new ArrayList<>();

    public BlastFurnace(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        ConfigurationSection initSec = this.config.getConfigurationSection("initial_explosion");
        this.initialExplosion = initSec != null ? new Aoe(initSec, this) : null;

        ConfigurationSection meteorSec = Configs.requireSection(this.config, "meteor");
        this.meteorDelayTicks = Configs.requireInt(meteorSec, "delay_ticks");
        this.meteorFallTicks = Configs.requireInt(meteorSec, "fall_ticks");
        this.meteorSpawnHeight = Configs.requireDouble(meteorSec, "spawn_height");
        if (this.meteorDelayTicks <= 0) {
            throw new IllegalStateException("BlastFurnace meteor.delay_ticks must be > 0, got " + meteorDelayTicks);
        }
        if (this.meteorFallTicks <= 0 || this.meteorFallTicks > this.meteorDelayTicks) {
            throw new IllegalStateException("BlastFurnace meteor.fall_ticks must be in [1, delay_ticks], got "
                    + meteorFallTicks + " (delay_ticks=" + meteorDelayTicks + ")");
        }
        this.meteorFallSound = SoundEffect.optional(meteorSec, "fall_sound");
        this.meteorWarningVisual = VisualEffect.optional(meteorSec, "warning_visual");
        this.meteorWarningIntervalTicks = meteorSec.isConfigurationSection("warning_visual")
                ? Configs.requireInt(meteorSec, "warning_interval_ticks")
                : 0;
        this.meteorVisual = VisualEffect.optional(meteorSec, "meteor_visual");
        this.meteorTrailVisual = VisualEffect.optional(meteorSec, "trail_visual");
        this.meteorExplosion = new Aoe(Configs.requireSection(meteorSec, "explosion"), this);
    }

    @Override
    public void onHit(Hero attacker, LivingEntity victim, Location hitLoc) {
        handleArrowImpact(attacker, hitLoc);
    }

    @Override
    public void onHitWall(Hero hero, Location location) {
        handleArrowImpact(hero, location);
    }

    @Override
    public void onExpire(Hero hero, Location location) {
        // Reaching max range / void fizzles silently (ult is already spent).
    }

    private void handleArrowImpact(Hero hero, Location impactLoc) {
        // Outer-wall rule: impacts outside the map's inner box fizzle with no explosion or meteor.
        if (GameManager.isOutsideInnerBounds(hero, impactLoc)) return;
        if (!PracticeManager.isWithinPracticeBounds(hero, impactLoc)) return;

        if (initialExplosion != null) {
            initialExplosion.detonate(impactLoc, currentDirection, hero, null, 0.0, 0.0);
        }

        // Step slightly back along the arrow path so a wall hit scans the open column in front of the wall.
        Location colBase = impactLoc.clone();
        if (currentDirection != null && currentDirection.lengthSquared() > 1e-6) {
            colBase.subtract(currentDirection.clone().normalize().multiply(COLUMN_BACKOFF));
        }

        Location landing = resolveMeteorLanding(hero, colBase);
        World world = landing.getWorld();
        if (world == null) return;

        double visualTopY = Math.min(world.getMaxHeight() - 1.0, landing.getY() + meteorSpawnHeight);
        Location spawnLoc = new Location(world, landing.getX(), Math.max(landing.getY() + 1.0, visualTopY), landing.getZ());
        activeMeteors.add(new PendingMeteor(hero, spawnLoc, landing));
    }

    /**
     * Scans downward from {@code meteorSpawnHeight} above {@code colBase} (capped at the world
     * ceiling and the map's inner box top so outer map ceilings are never treated as roofs),
     * ignoring barriers and passable blocks, and returns the top of the highest solid roof or
     * {@code colBase} when open sky.
     */
    private Location resolveMeteorLanding(Hero hero, Location colBase) {
        World world = colBase.getWorld();
        if (world == null) return colBase.clone();

        double maxScanY = world.getMaxHeight() - 1.0;
        BoundingBox inner = GameManager.innerBoundariesOf(hero);
        if (inner != null) {
            maxScanY = Math.min(maxScanY, inner.getMaxY());
        }
        double scanStartY = Math.min(maxScanY, colBase.getY() + meteorSpawnHeight);

        int bx = colBase.getBlockX();
        int bz = colBase.getBlockZ();
        int topBlockY = (int) Math.floor(scanStartY);
        int bottomBlockY = (int) Math.ceil(colBase.getY());

        for (int y = topBlockY; y >= bottomBlockY; y--) {
            Block block = world.getBlockAt(bx, y, bz);
            if (block.getType() == Material.BARRIER) continue;
            if (block.isSolid() && !block.isPassable()) {
                return new Location(world, colBase.getX(), y + 1.0, colBase.getZ());
            }
        }
        return colBase.clone();
    }

    @Override
    protected void onProjectileTick(Hero hero) {
        if (activeMeteors.isEmpty()) return;
        for (PendingMeteor meteor : new ArrayList<>(activeMeteors)) {
            if (meteor.tick()) {
                activeMeteors.remove(meteor);
            }
        }
    }

    @Override
    public void onOwnerLost(Hero hero) {
        super.onOwnerLost(hero);
        for (PendingMeteor meteor : new ArrayList<>(activeMeteors)) {
            meteor.cleanup();
        }
        activeMeteors.clear();
        if ((initialExplosion != null && initialExplosion.hasStatus()) || meteorExplosion.hasStatus()) {
            StatusEffects.removeAllFrom(this);
        }
    }

    private final class PendingMeteor {
        private final Hero hero;
        private final Location spawnLoc;
        private final Location landingLoc;
        private int ticksRemaining = meteorDelayTicks;
        private boolean fallStarted = false;
        private @Nullable ItemDisplay display;

        PendingMeteor(Hero hero, Location spawnLoc, Location landingLoc) {
            this.hero = hero;
            this.spawnLoc = spawnLoc;
            this.landingLoc = landingLoc;
        }

        private int warningTick = 0;

        boolean tick() {
            ticksRemaining--;
            if (meteorWarningIntervalTicks > 0 && warningTick++ % meteorWarningIntervalTicks == 0) {
                meteorWarningVisual.play(landingLoc, DOWN, hero.getSkin().getId());
            }
            if (ticksRemaining <= meteorFallTicks) {
                if (!fallStarted) {
                    fallStarted = true;
                    meteorFallSound.play(landingLoc, hero.getController());
                }
                double progress = 1.0 - ((double) Math.max(0, ticksRemaining) / (double) meteorFallTicks);
                Location pos = lerp(spawnLoc, landingLoc, progress);
                updateVisual(pos);
            }

            if (ticksRemaining <= 0) {
                finishVisual();
                meteorExplosion.detonate(landingLoc, DOWN, hero, null, 0.0, 0.0);
                return true;
            }
            return false;
        }

        private void updateVisual(Location pos) {
            String skinId = hero.getSkin().getId();
            if (display == null) {
                display = meteorVisual.spawnDisplay(pos, skinId);
                if (display != null) {
                    AbstractDisplayBuilder.orient(display, DOWN, meteorVisual.modelBackOffset());
                }
            } else if (!display.isDead()) {
                AbstractDisplayBuilder.follow(display, pos, DOWN, meteorVisual.modelBackOffset());
            }
            if (display == null) {
                meteorVisual.play(pos, DOWN, skinId);
            }
            meteorTrailVisual.play(pos, DOWN, skinId);
        }

        private void finishVisual() {
            if (display != null && !display.isDead()) {
                AbstractDisplayBuilder.follow(display, landingLoc, DOWN, meteorVisual.modelBackOffset());
                ItemDisplay last = display;
                display = null;
                Bukkit.getScheduler().runTaskLater(Heroes.getInstance(), last::remove, 2L);
            }
        }

        void cleanup() {
            if (display != null && !display.isDead()) {
                display.remove();
            }
            display = null;
        }

        private Location lerp(Location a, Location b, double t) {
            return new Location(a.getWorld(),
                    a.getX() + (b.getX() - a.getX()) * t,
                    a.getY() + (b.getY() - a.getY()) * t,
                    a.getZ() + (b.getZ() - a.getZ()) * t);
        }
    }
}
