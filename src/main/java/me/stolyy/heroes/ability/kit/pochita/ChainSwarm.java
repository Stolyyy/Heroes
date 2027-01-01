package me.stolyy.heroes.ability.kit.pochita;

import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.control.PlayerController;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.effect.AbstractDisplayBuilder;
import me.stolyy.heroes.vfx.effect.ItemBuilder;
import me.stolyy.heroes.vfx.effect.ItemDisplayBuilder;
import me.stolyy.heroes.vfx.effect.ModelRef;
import me.stolyy.heroes.vfx.effect.VisualEffect;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * The short-lived chains thrown out around Pokita while he rushes. Each one flies straight at its own
 * speed and is spent on the first enemy or wall it touches. They are ticked apart from the rush, so
 * chains already out keep flying after it ends or is cancelled.
 */
final class ChainSwarm {
    /** Lands one chain on {@code victim}; {@code velocity} is what the victim's velocity becomes. */
    @FunctionalInterface
    interface Strike {
        void land(Hero hero, LivingEntity victim, Vector velocity);
    }

    // Kept off the struck face so a chain spawned against a surface starts in the air beside it.
    private static final double SURFACE_GAP = 0.05;
    private static final int DISPLAY_SMOOTHING_TICKS = 1;

    private final int basePerTick;
    private int perTick;
    private final double boxWidth;
    private final double boxHeight;
    private final double forwardOffset;
    private final double speedMin;
    private final double speedMax;
    private final double maxClimb;
    private final double hitMaxClimb;
    private final int lifetimeTicks;
    private final double hitRadius;
    private final int baseRehitTicks;
    private int rehitTicks;
    private final double hitLift;
    private final double hitLeanRadians;

    private final @Nullable ModelRef model;
    private final @Nullable Material item;
    private final float displayScale;
    private final ItemDisplay.ItemDisplayTransform displayTransform;
    private final float spinRadiansPerTick;
    private final int displaysPerTick;
    private final double cameraClearRadius;
    private final VisualEffect particleVisual;

    private final Strike strike;
    private final List<Chain> chains = new ArrayList<>();
    private final Map<UUID, Integer> lastHitTick = new HashMap<>();
    private final Map<UUID, Long> propHitHistory = new HashMap<>();
    private int tick;
    private Hitbox sweep;

    private static final class Chain {
        final Location location;
        final Vector velocity;
        final boolean hasDisplay;
        int age;
        float spin;
        @Nullable ItemDisplay display;
        boolean hiddenFromCaster;
        boolean spent;

        Chain(Location location, Vector velocity, boolean hasDisplay) {
            this.location = location;
            this.velocity = velocity;
            this.hasDisplay = hasDisplay;
        }

        void remove() {
            spent = true;
            if (display != null) display.remove();
        }
    }

    ChainSwarm(ConfigurationSection config, ConfigurationSection displayConfig, VisualEffect particleVisual,
               double maxClimb, Strike strike) {
        this.basePerTick = Configs.requireInt(config, "per_tick");
        this.boxWidth = Configs.requireDouble(config, "box_width");
        this.boxHeight = Configs.requireDouble(config, "box_height");
        this.forwardOffset = Configs.requireDouble(config, "forward_offset");
        this.speedMin = Configs.requireDouble(config, "speed_min");
        this.speedMax = Configs.requireDouble(config, "speed_max");
        if (speedMin <= 0 || speedMax < speedMin) {
            throw new IllegalStateException("Chain Rush chains need 0 < speed_min <= speed_max, got "
                    + speedMin + " and " + speedMax);
        }
        this.maxClimb = maxClimb;
        this.hitMaxClimb = Configs.requireDouble(config, "hit_max_climb");
        if (hitMaxClimb <= 0) {
            throw new IllegalStateException("Chain Rush chains.hit_max_climb must be > 0, got " + hitMaxClimb);
        }
        this.lifetimeTicks = Configs.requireInt(config, "lifetime_ticks");
        this.hitRadius = Configs.requireDouble(config, "hit_radius");
        this.baseRehitTicks = Configs.requireInt(config, "rehit_ticks");
        reset();
        this.hitLift = Configs.requireDouble(config, "hit_lift");
        double hitLeanDeg = Configs.requireDouble(config, "hit_lean_deg");
        if (hitLeanDeg < 0 || hitLeanDeg >= 90) {
            throw new IllegalStateException("Chain Rush chains.hit_lean_deg must be in [0, 90), got " + hitLeanDeg);
        }
        this.hitLeanRadians = Math.toRadians(hitLeanDeg);

        this.model = displayConfig.contains("model")
                ? ModelRef.parse(Configs.requireSection(displayConfig, "model")) : null;
        this.item = model == null
                ? Material.valueOf(Configs.requireString(displayConfig, "item").toUpperCase()) : null;
        this.displayScale = (float) Configs.requireDouble(displayConfig, "scale");
        this.displayTransform = ItemDisplay.ItemDisplayTransform.valueOf(
                Configs.requireString(displayConfig, "transform").toUpperCase());
        this.spinRadiansPerTick = (float) Math.toRadians(Configs.requireDouble(displayConfig, "spin_deg_per_tick"));
        this.displaysPerTick = Configs.requireInt(displayConfig, "per_tick");
        this.cameraClearRadius = Configs.requireDouble(displayConfig, "camera_clear_radius");
        this.particleVisual = particleVisual;
        this.strike = strike;
    }

    /** Replaces how many chains come out each tick and how soon the same enemy can be hit again, until {@link #reset}. */
    void set(int perTick, int rehitTicks) {
        if (rehitTicks < 1) {
            throw new IllegalStateException("Chain Rush rehit_ticks must be >= 1, got " + rehitTicks);
        }
        this.perTick = perTick;
        this.rehitTicks = rehitTicks;
    }

    void reset() {
        set(basePerTick, baseRehitTicks);
    }

    /** {@code velocity} with its upward part limited to {@code maxClimb}; falling is never limited. */
    static Vector capClimb(Vector velocity, double maxClimb) {
        return velocity.setY(Math.min(velocity.getY(), maxClimb));
    }

    /** Binds the chains to the caster's current body. Call from inside the cast, so hits are credited to it. */
    void prepare(Hero hero) {
        LivingEntity self = hero.getController().getEntity();
        Location center = hero.getController().getCenter();
        sweep = Hitbox.cylinder(center, new Vector(0, 0, 1), hitRadius, speedMax)
                .exclude(self)
                .excludeTeammates(self)
                .filter(victim -> !lastHitTick.containsKey(victim.getUniqueId()))
                .filter(victim -> PracticeManager.isWithinPracticeBounds(hero, victim.getLocation()))
                .shareWorldTargetHistory(propHitHistory)
                .checkWalls(true)
                .pierce(false);
    }

    /** Throws out this tick's chains around the caster, all flying along {@code direction} (unit length). */
    void spawn(Hero hero, Vector direction) {
        Location center = hero.getController().getCenter();
        double yaw = Math.toRadians(hero.getController().getLocation().getYaw());
        Vector ahead = new Vector(-Math.sin(yaw), 0, Math.cos(yaw));
        Vector side = new Vector(ahead.getZ(), 0, -ahead.getX());

        for (int i = 0; i < perTick; i++) {
            Vector offset = direction.clone().multiply(forwardOffset)
                    .add(side.clone().multiply(centered(boxWidth)))
                    .add(ahead.clone().multiply(centered(boxWidth)))
                    .add(new Vector(0, centered(boxHeight), 0));
            Location start = reachable(center, offset);
            if (!PracticeManager.isWithinPracticeBounds(hero, start)) continue;
            double speed = speedMin + ThreadLocalRandom.current().nextDouble() * (speedMax - speedMin);
            Vector velocity = capClimb(direction.clone().multiply(speed), maxClimb);
            chains.add(new Chain(start, velocity, i < displaysPerTick));
        }
    }

    private static double centered(double size) {
        return (ThreadLocalRandom.current().nextDouble() - 0.5) * size;
    }

    /** The point {@code offset} from {@code center}, or the near side of the first surface in between. */
    private static Location reachable(Location center, Vector offset) {
        double distance = offset.length();
        if (distance < SURFACE_GAP) return center.clone();
        RayTraceResult wall = center.getWorld().rayTraceBlocks(
                center, offset, distance, FluidCollisionMode.NEVER, true);
        if (wall == null) return center.clone().add(offset);
        return wall.getHitPosition()
                .add(wall.getHitBlockFace().getDirection().multiply(SURFACE_GAP))
                .toLocation(center.getWorld());
    }

    void tick(Hero hero) {
        tick++;
        lastHitTick.values().removeIf(last -> tick - last >= rehitTicks);
        long now = System.currentTimeMillis();
        propHitHistory.values().removeIf(last -> now - last >= (long) rehitTicks * Heroes.MS_PER_TICK);
        if (chains.isEmpty()) return;

        // A hit can end the game, which clears the swarm while it is being walked.
        for (Chain chain : List.copyOf(chains)) {
            if (!chain.spent) step(hero, chain);
        }
        chains.removeIf(chain -> chain.spent);
        if (chains.isEmpty()) return;
        Location eye = seenEye(hero);
        for (Chain chain : chains) draw(hero, chain, eye);
    }

    private void step(Hero hero, Chain chain) {
        Location end = chain.location.clone().add(chain.velocity);
        Iterator<LivingEntity> hits = sweep.moveTo(chain.location)
                .reorient(chain.velocity)
                .resize(chain.velocity.length())
                .get().iterator();
        if (hits.hasNext()) {
            LivingEntity victim = hits.next();
            lastHitTick.put(victim.getUniqueId(), tick);
            chain.remove();
            // Without the lift, ground friction and gravity take the victim out of the swarm between hits.
            Vector push = leanAhead(hero, victim, chain.velocity).add(new Vector(0, hitLift, 0));
            strike.land(hero, victim, capClimb(push, hitMaxClimb));
            return;
        }
        chain.age++;
        if (sweep.getWallHitLocation() != null || chain.age >= lifetimeTicks
                || !PracticeManager.isWithinPracticeBounds(hero, end)) {
            chain.remove();
            return;
        }
        chain.location.add(chain.velocity);
    }

    /**
     * {@code velocity} turned sideways toward the line straight ahead of the caster, so a victim beside that line
     * drifts back onto it. The turn grows with the distance from the line, up to the full lean at the swarm's edge.
     * A victim behind him is pushed straight on.
     */
    private Vector leanAhead(Hero hero, LivingEntity victim, Vector velocity) {
        double yaw = Math.toRadians(hero.getController().getLocation().getYaw());
        Vector ahead = new Vector(-Math.sin(yaw), 0, Math.cos(yaw));
        Vector left = new Vector(ahead.getZ(), 0, -ahead.getX());
        Vector offset = victim.getLocation().subtract(hero.getController().getLocation()).toVector();
        if (offset.dot(ahead) < 0) return velocity.clone();
        double share = Math.clamp(offset.dot(left) / (boxWidth / 2), -1.0, 1.0);
        // Positive rotation around Y turns toward his left.
        return velocity.clone().rotateAroundY(-share * hitLeanRadians);
    }

    private void draw(Hero hero, Chain chain, Location eye) {
        boolean inCamera = chain.location.distanceSquared(eye) < cameraClearRadius * cameraClearRadius;
        if (!chain.hasDisplay) {
            // Particles go to everyone or no one; the chains with a display still show opponents this space.
            if (!inCamera) particleVisual.play(chain.location, chain.velocity, hero.getSkin().getId());
            return;
        }

        chain.spin += spinRadiansPerTick;
        if (chain.display == null) {
            chain.display = spawnDisplay(hero, chain);
        } else {
            AbstractDisplayBuilder.follow(chain.display, chain.location, chain.velocity, 0, chain.spin);
        }
        if (inCamera != chain.hiddenFromCaster && hero.getController() instanceof PlayerController caster) {
            chain.hiddenFromCaster = inCamera;
            if (inCamera) caster.getPlayer().hideEntity(Heroes.getInstance(), chain.display);
            else caster.getPlayer().showEntity(Heroes.getInstance(), chain.display);
        }
    }

    private ItemDisplay spawnDisplay(Hero hero, Chain chain) {
        ItemDisplayBuilder builder = ItemDisplayBuilder.create(chain.location)
                .scale(displayScale)
                .transformType(displayTransform)
                .oriented(chain.velocity, 0)
                .smooth(DISPLAY_SMOOTHING_TICKS, DISPLAY_SMOOTHING_TICKS);
        if (model != null) builder.modelData(model, hero.getSkin().getId());
        else builder.item(ItemBuilder.from(item));
        return builder.spawn();
    }

    /**
     * Where the caster's camera is relative to chains drawn at their server positions. His own client is
     * ahead of the server by his ping and draws displays a tick late, so at rush speed chains look
     * a block or more further back to him than they are here.
     */
    private Location seenEye(Hero hero) {
        Location eye = hero.getController().getEyeLocation();
        if (!(hero.getController() instanceof PlayerController caster)) return eye;
        Player player = caster.getPlayer();
        double lagTicks = (double) player.getPing() / Heroes.MS_PER_TICK + DISPLAY_SMOOTHING_TICKS;
        return eye.add(hero.getMeasuredVelocity().multiply(lagTicks));
    }

    void clear() {
        chains.forEach(Chain::remove);
        chains.clear();
        lastHitTick.clear();
        propHitHistory.clear();
    }
}
