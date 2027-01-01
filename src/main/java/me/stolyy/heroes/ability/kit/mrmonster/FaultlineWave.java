package me.stolyy.heroes.ability.kit.mrmonster;

import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.game.PracticeArena;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.BlockDisplayBuilder;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import me.stolyy.heroes.vfx.effect.VisualEffect;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Grounded form of Mr. Monster's Faultline ({@code type: faultlinewave}): a tall terrain-following
 * shockwave that steps up/down terrain within {@code max_step_up} / {@code max_step_down} per
 * 1-block probe, stops at walls, cliffs, and barriers, sweeps its hitbox along centerline ground Y,
 * and erupts per-column real-{@code BlockData} displays.
 */
public class FaultlineWave extends BaseAbility {
    private static final double PROBE_STEP = 1.0;

    private record SurfaceHit(Block block, double topY) {}

    private final double range;
    private final double waveSpeed;
    private final double minWidth;
    private final double maxWidth;
    private final double height;
    private final double kbAngleDeg;
    private final boolean blockDuringPrimary;
    private final int maxStepUp;
    private final int maxStepDown;
    private final int startProbeDown;
    private final int blockDisplayTicks;
    private final double blockSpacing;

    private final SoundEffect groundSound;
    private final SoundEffect hitSound;
    private final VisualEffect waveVisual;

    private boolean waveActive;
    private double waveFront;
    private double currentGroundY;
    private Location waveOriginXZ;
    private Location lastFrontPoint;
    private Vector waveDirection;
    private final Map<UUID, Long> waveHits = new HashMap<>();

    public FaultlineWave(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.range = Configs.requireDouble(this.config, "range");
        this.waveSpeed = Configs.requireDouble(this.config, "wave_speed");
        this.minWidth = Configs.requireDouble(this.config, "min_width");
        this.maxWidth = Configs.requireDouble(this.config, "max_width");
        this.height = Configs.requireDouble(this.config, "height");
        this.kbAngleDeg = Configs.requireDouble(this.config, "kb_angle_deg");
        this.blockDuringPrimary = Configs.requireBoolean(this.config, "block_during_primary");
        this.maxStepUp = Configs.requireInt(this.config, "max_step_up");
        this.maxStepDown = Configs.requireInt(this.config, "max_step_down");
        this.startProbeDown = Configs.requireInt(this.config, "start_probe_down");
        this.blockDisplayTicks = Configs.requireInt(this.config, "visuals.block_display_ticks");
        this.blockSpacing = Configs.requireDouble(this.config, "visuals.block_spacing");
        this.groundSound = new SoundEffect(Configs.requireSection(this.config, "visuals.ground_sound"));
        this.hitSound = new SoundEffect(Configs.requireSection(this.config, "visuals.hit_sound"));
        this.waveVisual = new VisualEffect(Configs.requireSection(this.config, "visuals.wave_visual"));
    }

    @Override
    protected boolean canUse(Hero hero) {
        if (waveActive) return false;
        if (blockDuringPrimary && MonsterKit.isLeaping(hero)) return false;
        return !MonsterKit.isClapping(hero);
    }

    @Override
    public void perform(Hero hero) {
        start(hero);
    }

    /** Sends out the wave from the ground below him. False with none close enough, and then nothing happens. */
    boolean start(Hero hero) {
        MonsterKit.takeOverLaunch(hero);
        Location feet = hero.getController().getLocation();
        // Start from the ground directly below Mr. Monster (Claude #4: he can cast up to 3 blocks up).
        SurfaceHit startSurface = probeSurface(feet.getWorld(), feet.getX(), feet.getZ(), feet.getY(), 1, startProbeDown);
        if (startSurface == null) return false;

        groundSound.play(feet, hero.getController());
        waveActive = true;
        waveFront = 0.0;
        currentGroundY = startSurface.topY();
        waveHits.clear();

        Vector look = feet.getDirection();
        look.setY(0);
        if (look.lengthSquared() < 1.0E-6) look = new Vector(1, 0, 0);
        waveDirection = look.normalize();
        waveOriginXZ = new Location(feet.getWorld(), feet.getX(), currentGroundY, feet.getZ());
        lastFrontPoint = waveOriginXZ.clone();
        return true;
    }

    @Override
    protected void onTick(Hero hero) {
        if (!waveActive) return;
        LivingEntity self = hero.getController() != null ? hero.getController().getEntity() : null;
        if (self == null) {
            waveActive = false;
            return;
        }

        double targetFront = Math.min(range, waveFront + waveSpeed);
        World world = waveOriginXZ.getWorld();
        if (world == null) {
            waveActive = false;
            return;
        }

        double cursor = waveFront;
        boolean stopped = false;

        while (cursor < targetFront) {
            double next = Math.min(targetFront, cursor + PROBE_STEP);
            double subLen = next - cursor;

            double probeX = waveOriginXZ.getX() + waveDirection.getX() * next;
            double probeZ = waveOriginXZ.getZ() + waveDirection.getZ() * next;

            SurfaceHit nextSurface = probeSurface(world, probeX, probeZ, currentGroundY, maxStepUp, maxStepDown);
            if (nextSurface == null) {
                stopped = true;
                break;
            }

            Location frontPoint = new Location(world, probeX, nextSurface.topY(), probeZ);
            if (!PracticeManager.isWithinPracticeBounds(hero, frontPoint)) {
                stopped = true;
                break;
            }

            currentGroundY = nextSurface.topY();
            double width = widthAt(next);

            Location segmentStart = new Location(
                    world,
                    waveOriginXZ.getX() + waveDirection.getX() * cursor,
                    currentGroundY + height / 2.0,
                    waveOriginXZ.getZ() + waveDirection.getZ() * cursor);

            Hitbox.box(segmentStart, waveDirection, width, height, Math.max(0.1, subLen))
                    .exclude(self)
                    .excludeTeammates(self)
                    .filter(victim -> PracticeManager.isWithinPracticeBounds(hero, victim.getLocation()))
                    .shareHitHistory(waveHits)
                    .onHit(victim -> {
                        hitSound.play(victim.getEyeLocation(), hero.getController());
                        hit(hero, victim)
                                .damage(damage)
                                .knockback(knockback)
                                .direction(waveDirection)
                                .pitch(kbAngleDeg)
                                .execute();
                    })
                    .check();

            spawnBlockFront(hero, world, probeX, probeZ, currentGroundY, width);
            waveVisual.play(frontPoint);
            lastFrontPoint = frontPoint;

            cursor = next;
        }

        waveFront = cursor;
        if (stopped || waveFront >= range) {
            waveActive = false;
            if (lastFrontPoint != null) {
                MonsterKit.plantEcho(hero, lastFrontPoint);
            }
        }
    }

    private double widthAt(double distance) {
        return minWidth + (distance / range) * (maxWidth - minWidth);
    }

    private void spawnBlockFront(Hero hero, World world, double centerX, double centerZ, double refY, double width) {
        PracticeArena arena = PracticeManager.practiceArenaOf(hero);
        Vector side = waveDirection.clone().crossProduct(new Vector(0, 1, 0)).normalize();
        for (double w = -width / 2.0; w <= width / 2.0; w += blockSpacing) {
            double colX = centerX + side.getX() * w;
            double colZ = centerZ + side.getZ() * w;
            SurfaceHit colSurface = probeSurface(world, colX, colZ, refY, maxStepUp, maxStepDown);
            if (colSurface == null) continue;
            if (arena != null && !arena.contains(new Location(world, colX, colSurface.topY(), colZ))) continue;
            BlockDisplayBuilder.riseAndFallBlock(colSurface.block(), (float) height, blockDisplayTicks);
        }
    }

    /**
     * Probes column {@code (x, z)} for the valid solid non-barrier ground surface nearest to
     * {@code refY} within {@code [-maxDown, +maxUp]} using each block's actual top height (slabs,
     * stairs). Choosing the nearest candidate ensures the wave runs under overhead bridges rather
     * than hopping onto them.
     */
    private static @Nullable SurfaceHit probeSurface(World world, double x, double z,
                                                     double refY, int maxUp, int maxDown) {
        int bx = (int) Math.floor(x);
        int bz = (int) Math.floor(z);
        int baseY = (int) Math.floor(refY);
        int minY = Math.max(world.getMinHeight(), baseY - maxDown - 1);
        int maxY = Math.min(world.getMaxHeight() - 1, baseY + maxUp);

        SurfaceHit best = null;
        double bestDiff = Double.MAX_VALUE;

        for (int by = minY; by <= maxY; by++) {
            Block block = world.getBlockAt(bx, by, bz);
            Material mat = block.getType();
            if (mat.isAir() || mat == Material.BARRIER || !mat.isSolid()) continue;

            BoundingBox bb = block.getBoundingBox();
            double topY = bb.getVolume() > 0 ? bb.getMaxY() : by + 1.0;

            double delta = topY - refY;
            if (delta > maxUp + 1e-6 || -delta > maxDown + 1e-6) continue;

            // Surface must be exposed from above (not buried inside a solid wall or barrier).
            int aboveY = (int) Math.floor(topY + 0.05);
            if (aboveY != by) {
                Block above = world.getBlockAt(bx, aboveY, bz);
                if (above.getType().isSolid()) continue;
            }

            double diff = Math.abs(delta);
            if (diff < bestDiff) {
                bestDiff = diff;
                best = new SurfaceHit(block, topY);
            }
        }
        return best;
    }

    @Override
    public boolean isIndependent() {
        return true;
    }

    @Override
    public void onOwnerLost(Hero hero) {
        super.onOwnerLost(hero);
        waveActive = false;
        waveHits.clear();
    }
}
