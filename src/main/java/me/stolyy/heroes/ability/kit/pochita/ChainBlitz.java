package me.stolyy.heroes.ability.kit.pochita;

import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.ability.Ability;
import me.stolyy.heroes.ability.template.Dash;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.mechanics.StatusEffects;
import me.stolyy.heroes.physics.BodyPath;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import org.bukkit.Bukkit;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Chain Blitz (PRIMARY, {@code type: chainblitz}), after Flush's Lightning Blitz: a chain shoots out up to
 * {@code chain_range} blocks or to the first wall, hitting everyone it passes. {@code pull_delay} later it
 * goes taut and rips Pokita along it to where it stopped, hitting everyone on the way again. The pull follows a
 * {@link BodyPath}, so it slides past corners and over low ledges. Reaching a wall hops him up by {@code wall_hop}.
 * Hits don't knock him about while he is pulled: each one would replace a step of the pull and leave him short of the end.
 * Sneaking as he throws it, he only throws the chain and stays where he is.
 * Chain Slash, a stun or a hold lets go early. It and Chain Rush both drive his movement, so the later one ends
 * the other.
 */
public class ChainBlitz extends Dash {
    private static final double TIP_GAP = 0.05;
    private static final double BODY_GAP = 0.05;
    private static final double MIN_PULL = 0.5;
    private static final double GRAVITY = 0.08;
    private static final double FALL_DRAG = 0.98;
    private static final double SIDE_DRAG = 0.91;

    private final double chainSpeed;
    private final double chainRange;
    private final double chainDamage;
    private final double chainKnockback;
    private final double chainRadius;
    private final int pullDelayTicks;
    private final double maxPullDistance;
    private final double wallHop;
    private final SoundEffect fireSound;
    private final SoundEffect chainHitSound;
    private final SoundEffect latchSound;
    private final BlockData linkBlock;
    private final float linkScale;
    private final double cameraClearRadius;

    private @Nullable Chain chain;
    private double pullSpeed;
    private int pullTicks;
    private Vector lastKnock = new Vector();
    private int lastKnockTick = Integer.MIN_VALUE;

    public ChainBlitz(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.chainSpeed = Configs.requireDouble(this.config, "chain_speed");
        this.chainRange = Configs.requireDouble(this.config, "chain_range");
        this.chainDamage = Configs.requireDouble(this.config, "chain_damage");
        this.chainKnockback = Configs.requireDouble(this.config, "chain_knockback");
        this.chainRadius = Configs.requireDouble(this.config, "chain_radius");
        this.pullDelayTicks = (int) Math.round(Configs.requireDouble(this.config, "pull_delay") * Heroes.TICKS_PER_SECOND);
        this.maxPullDistance = Configs.requireDouble(this.config, "max_pull_distance");
        this.wallHop = Configs.requireDouble(this.config, "wall_hop");
        this.fireSound = SoundEffect.optional(this.config, "visuals.fire_sound");
        this.chainHitSound = SoundEffect.optional(this.config, "visuals.chain_hit_sound");
        this.latchSound = SoundEffect.optional(this.config, "visuals.latch_sound");
        ConfigurationSection display = Configs.requireSection(this.config, "visuals.chain_display");
        this.linkBlock = Material.valueOf(Configs.requireString(display, "block").toUpperCase()).createBlockData();
        this.linkScale = (float) Configs.requireDouble(display, "scale");
        if (linkScale <= 0) throw new IllegalStateException("ChainBlitz chain_display.scale must be > 0, got " + linkScale);
        this.cameraClearRadius = Configs.requireDouble(display, "camera_clear_radius");
    }

    @Override
    protected boolean canUse(Hero hero) {
        return super.canUse(hero) && chain == null;
    }

    @Override
    public void perform(Hero hero) {
        hero.findAbility(ChainRev.class).ifPresent(rush -> rush.cancelRev(hero));
        Location eye = hero.getController().getEyeLocation();
        Vector dir = eye.getDirection().normalize();
        chain = new Chain(eye, dir, PracticeManager.clampPracticeRange(hero, eye, dir, chainRange),
                !hero.getController().isSneaking());
        fireSound.play(eye, hero.getController());
    }

    /** Drops the chain and stops the pull where he is. */
    void release(Hero hero) {
        currentDash = null;
        dropChain(hero);
    }

    private void dropChain(Hero hero) {
        hero.getAttributes().removeKnockbackTakenModifier(this);
        if (chain == null) return;
        chain.links.forEach(ChainLink::remove);
        chain.links.clear();
        chain = null;
    }

    @Override
    public void onAbilityUse(Hero hero, Ability ability) {
        if (ability instanceof ChainRev) release(hero);
    }

    @Override
    public void onKnockbackTaken(Hero hero, Entity source, Vector knockback) {
        super.onKnockbackTaken(hero, source, knockback);
        lastKnock = knockback.clone();
        lastKnockTick = Bukkit.getCurrentTick();
    }

    @Override
    protected boolean shouldEndDash(Hero hero) {
        return hero.status().blocks(StatusEffects.Restriction.MOVE);
    }

    @Override
    protected void onDashEnd(Hero hero) {
        dropChain(hero);
    }

    @Override
    protected void onDashTick(Hero hero) {
        if (chain == null) return;
        Chain active = chain;
        if (currentDash == null && active.fly(hero)) {
            if (active.pulls) startPull(hero, active);
            else dropChain(hero);
        }
        // A hit that ended the game has already cleared the chain.
        if (chain == active) active.draw(hero);
    }

    private void startPull(Hero hero, Chain active) {
        Controller controller = hero.getController();
        if (shouldEndDash(hero) || !active.world.equals(controller.getLocation().getWorld())) {
            dropChain(hero);
            return;
        }
        BodyPath path = BodyPath.toward(active.world, pullStart(hero, active.world), active.bodyTarget(), maxPullDistance);
        double distance = path.length();
        if (distance < MIN_PULL) {
            if (active.hitWall()) hop(controller);
            dropChain(hero);
            return;
        }
        pullTicks = Math.max(1, (int) Math.ceil(distance / speed));
        pullSpeed = distance / pullTicks;
        activationSound.play(controller.getLocation(), controller);
        hero.getAttributes().addKnockbackTakenMultiplier(this, 0);
        currentDash = new PathPull(hero, path, active.hitWall());
    }

    /**
     * Where his body center will be when the pull reaches his client. He keeps moving for a round trip after the
     * position the server has, so a pull planned from there would end as far off as he fell or was knocked in that time.
     */
    private Vector pullStart(Hero hero, World world) {
        Controller controller = hero.getController();
        Vector center = controller.getLocation().add(0, BodyPath.HEIGHT / 2, 0).toVector();
        long roundTrip = controller.getEntity() instanceof Player player
                ? Math.round(player.getPing() / (double) Heroes.MS_PER_TICK) : 0;
        Vector velocity = hero.getMeasuredVelocity();
        Vector moved = new Vector();
        long knockedAt = roundTrip - ((long) Bukkit.getCurrentTick() - lastKnockTick);
        // One more than the round trip: the first step of the pull goes out on the next tick.
        for (int i = 0; i <= roundTrip; i++) {
            if (i == knockedAt) velocity = lastKnock.clone();
            else {
                double fall = controller.isOnGround() ? velocity.getY() : (velocity.getY() - GRAVITY) * FALL_DRAG;
                velocity = new Vector(velocity.getX() * SIDE_DRAG, fall, velocity.getZ() * SIDE_DRAG);
            }
            moved.add(velocity);
        }
        double distance = moved.length();
        return distance < 0.01 ? center
                : BodyPath.along(world, center, moved.multiply(1 / distance), distance).end();
    }

    private void hop(Controller controller) {
        controller.setVelocity(new Vector(0, wallHop, 0));
    }

    @Override
    protected double dashSpeed() {
        return pullSpeed;
    }

    @Override
    protected int dashTicks() {
        return pullTicks;
    }

    @Override
    public void onDeath(Hero hero) {
        super.onDeath(hero);
        release(hero);
    }

    @Override
    public void onOwnerLost(Hero hero) {
        super.onOwnerLost(hero);
        release(hero);
    }

    private final class PathPull extends DashInstance {
        private final BodyPath path;
        private final boolean hopAtEnd;
        private boolean arrived;

        PathPull(Hero hero, BodyPath path, boolean hopAtEnd) {
            super(hero, path.end().clone().subtract(path.at(0)).normalize());
            this.path = path;
            this.hopAtEnd = hopAtEnd;
        }

        @Override
        public boolean tick() {
            boolean pulling = elapsed < pullTicks;
            if (pulling) velocity.copy(path.at((elapsed + 1) * pullSpeed).subtract(path.at(elapsed * pullSpeed)));
            boolean over = super.tick();
            if (!pulling && !arrived) {
                arrived = true;
                hero.getAttributes().removeKnockbackTakenModifier(ChainBlitz.this);
                if (hopAtEnd) hop(hero.getController());
            }
            return over;
        }
    }

    private final class Chain {
        final World world;
        final Vector dir;
        final double range;
        /** False when he was sneaking as he threw it: the chain only hits, and he stays where he is. */
        final boolean pulls;
        final Vector end;
        final List<ChainLink> links = new ArrayList<>();
        final Set<UUID> hit = new HashSet<>();
        double travelled;
        boolean stopped;
        @Nullable BlockFace hitFace;
        int delayLeft = pullDelayTicks;

        Chain(Location from, Vector dir, double range, boolean pulls) {
            this.world = from.getWorld();
            this.dir = dir;
            this.range = range;
            this.pulls = pulls;
            this.end = from.toVector();
        }

        /** Moves the tip one tick, or waits out the delay once it has stopped. True when it is time to pull. */
        boolean fly(Hero hero) {
            if (stopped) return delayLeft-- <= 0;
            Location tip = end.toLocation(world);
            double step = Math.max(0.0, Math.min(chainSpeed, range - travelled));
            RayTraceResult wall = step > 1.0E-6
                    ? world.rayTraceBlocks(tip, dir, step + TIP_GAP, FluidCollisionMode.NEVER, true) : null;
            double move = wall != null ? Math.max(0.0, wall.getHitPosition().distance(end) - TIP_GAP) : step;

            LivingEntity self = hero.getController().getEntity();
            for (LivingEntity victim : Hitbox.box(tip, dir, chainRadius * 2, chainRadius * 2, move + chainRadius)
                    .exclude(self)
                    .excludeTeammates(self)
                    .checkWalls(true)
                    .filter(v -> PracticeManager.isWithinPracticeBounds(hero, v.getLocation()))
                    .attackDamage(chainDamage)
                    .get()) {
                if (!hit.add(victim.getUniqueId())) continue;
                chainHitSound.play(victim.getEyeLocation(), hero.getController());
                hit(hero, victim)
                        .damage(chainDamage)
                        .knockback(chainKnockback)
                        .direction(dir)
                        .execute();
            }

            end.add(dir.clone().multiply(move));
            travelled += move;
            if (wall != null || travelled >= range - 1.0E-6) {
                stopped = true;
                hitFace = wall != null ? wall.getHitBlockFace() : null;
                latchSound.play(end.toLocation(world), hero.getController());
            }
            return false;
        }

        boolean hitWall() {
            return hitFace != null && hitFace.getModY() == 0;
        }

        /** Where his body ends up: with its center on the tip, moved off whatever the chain hit so he fits beside it. */
        Vector bodyTarget() {
            if (hitFace == null) return end.clone();
            double half = (hitFace.getModY() == 0 ? BodyPath.WIDTH : BodyPath.HEIGHT) / 2;
            return end.clone().add(hitFace.getDirection().multiply(half + BODY_GAP));
        }

        /** Lays links from the tip back to him, leaving the space in front of his camera clear. */
        void draw(Hero hero) {
            Vector back = hero.getController().getCenter().toVector().subtract(end);
            double length = back.length() - cameraClearRadius;
            int wanted = length <= 0 ? 0 : (int) Math.ceil(length / linkScale);
            while (links.size() > wanted) links.removeLast().remove();
            if (wanted == 0) return;
            back.normalize();
            for (int i = 0; i < wanted; i++) {
                Location at = end.clone().add(back.clone().multiply(i * (double) linkScale)).toLocation(world);
                if (i == links.size()) links.add(new ChainLink(at, linkBlock));
                links.get(i).place(at, back, linkScale, linkScale);
            }
        }
    }
}
