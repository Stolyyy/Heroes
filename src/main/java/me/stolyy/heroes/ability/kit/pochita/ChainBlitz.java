package me.stolyy.heroes.ability.kit.pochita;

import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.ability.Ability;
import me.stolyy.heroes.ability.template.Dash;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.mechanics.StatusEffects;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.AbstractDisplayBuilder;
import me.stolyy.heroes.vfx.effect.BlockDisplayBuilder;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Chain Blitz (PRIMARY, {@code type: chainblitz}), after Flush's Lightning Blitz: a chain shoots out up to
 * {@code chain_range} blocks or to the first wall, hitting everyone it passes. {@code pull_delay} later it
 * goes taut and rips Pokita along it to where it stopped, hitting everyone on the way again. Chain Slash,
 * a stun or a hold lets go early. It and Chain Rush both drive his movement, so the later one ends the other.
 */
public class ChainBlitz extends Dash {
    // The chain block's links run along +Y; displays are aimed along +Z.
    private static final Quaternionf LINKS_FORWARD = new Quaternionf().rotateX((float) Math.PI / 2);
    private static final double WALL_GAP = 0.6;
    private static final double MIN_PULL = 0.5;

    private final double chainSpeed;
    private final double chainRange;
    private final double chainDamage;
    private final double chainKnockback;
    private final double chainRadius;
    private final int pullDelayTicks;
    private final double maxPullDistance;
    private final SoundEffect fireSound;
    private final SoundEffect chainHitSound;
    private final SoundEffect latchSound;
    private final BlockData linkBlock;
    private final float linkScale;
    private final double cameraClearRadius;

    private @Nullable Chain chain;
    private double pullSpeed;
    private int pullTicks;

    public ChainBlitz(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.chainSpeed = Configs.requireDouble(this.config, "chain_speed");
        this.chainRange = Configs.requireDouble(this.config, "chain_range");
        this.chainDamage = Configs.requireDouble(this.config, "chain_damage");
        this.chainKnockback = Configs.requireDouble(this.config, "chain_knockback");
        this.chainRadius = Configs.requireDouble(this.config, "chain_radius");
        this.pullDelayTicks = (int) Math.round(Configs.requireDouble(this.config, "pull_delay") * Heroes.TICKS_PER_SECOND);
        this.maxPullDistance = Configs.requireDouble(this.config, "max_pull_distance");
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
        Location eye = hero.getController().getEyeLocation();
        Vector dir = eye.getDirection().normalize();
        Location from = eye.clone().add(dir.clone().multiply(0.5));
        chain = new Chain(hero, from, dir, PracticeManager.clampPracticeRange(hero, from, dir, chainRange));
        fireSound.play(eye, hero.getController());
    }

    /** Drops the chain and stops the pull where he is. */
    void release() {
        currentDash = null;
        dropChain();
    }

    private void dropChain() {
        if (chain == null) return;
        chain.links.forEach(BlockDisplay::remove);
        chain.links.clear();
        chain = null;
    }

    @Override
    public void onAbilityUse(Hero hero, Ability ability) {
        if (ability instanceof ChainRev) release();
    }

    @Override
    protected boolean shouldEndDash(Hero hero) {
        return hero.status().blocks(StatusEffects.Restriction.MOVE);
    }

    @Override
    protected void onDashEnd(Hero hero) {
        dropChain();
    }

    @Override
    protected void onDashTick(Hero hero) {
        if (chain == null) return;
        Chain active = chain;
        if (currentDash == null && active.fly(hero)) startPull(hero, active);
        // A hit that ended the game has already cleared the chain.
        if (chain == active) active.draw(hero);
    }

    private void startPull(Hero hero, Chain active) {
        Controller controller = hero.getController();
        Vector to = active.end.clone().subtract(controller.getCenter().toVector());
        double distance = Math.min(to.length(), maxPullDistance);
        if (distance < MIN_PULL || shouldEndDash(hero) || !active.world.equals(controller.getLocation().getWorld())) {
            dropChain();
            return;
        }
        hero.findAbility(ChainRev.class).filter(ChainRev::isActive).ifPresent(rush -> rush.cancelRev(hero));
        pullTicks = Math.max(1, (int) Math.ceil(distance / speed));
        pullSpeed = distance / pullTicks;
        activationSound.play(controller.getLocation(), controller);
        currentDash = new DashInstance(hero, to.normalize());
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
        release();
    }

    @Override
    public void onOwnerLost(Hero hero) {
        super.onOwnerLost(hero);
        release();
    }

    private final class Chain {
        final World world;
        final Vector dir;
        final double range;
        final Vector end;
        final List<BlockDisplay> links = new ArrayList<>();
        final Set<UUID> hit = new HashSet<>();
        double travelled;
        boolean stopped;
        int delayLeft = pullDelayTicks;

        Chain(Hero hero, Location from, Vector dir, double range) {
            this.world = from.getWorld();
            this.dir = dir;
            this.range = range;
            this.end = from.toVector();
        }

        /** Moves the tip one tick, or waits out the delay once it has stopped. True when it is time to pull. */
        boolean fly(Hero hero) {
            if (stopped) return delayLeft-- <= 0;
            Location tip = end.toLocation(world);
            double step = Math.max(0.0, Math.min(chainSpeed, range - travelled));
            RayTraceResult wall = step > 1.0E-6
                    ? world.rayTraceBlocks(tip, dir, step + WALL_GAP, FluidCollisionMode.NEVER, true) : null;
            double move = wall != null ? Math.max(0.0, wall.getHitPosition().distance(end) - WALL_GAP) : step;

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
                latchSound.play(end.toLocation(world), hero.getController());
            }
            return false;
        }

        /** Lays links from the tip back to him, leaving the space in front of his camera clear. */
        void draw(Hero hero) {
            Vector back = hero.getController().getCenter().toVector().subtract(end);
            double length = back.length() - cameraClearRadius;
            int wanted = length <= 0 ? 0 : (int) Math.ceil(length / linkScale);
            while (links.size() > wanted) links.removeLast().remove();
            if (wanted == 0) return;
            back.normalize();
            Quaternionf aim = AbstractDisplayBuilder.calculateRotation(back);
            // Centres the block's corner origin on the line.
            Vector3f offset = aim.transform(new Vector3f(-linkScale / 2, linkScale / 2, 0));
            Transformation pose = new Transformation(offset, aim, new Vector3f(linkScale), LINKS_FORWARD);
            for (int i = 0; i < wanted; i++) {
                Location at = end.clone().add(back.clone().multiply(i * (double) linkScale)).toLocation(world);
                if (i == links.size()) {
                    links.add(BlockDisplayBuilder.create(at).block(linkBlock).smooth(1, 1).spawn());
                } else {
                    links.get(i).teleport(at);
                }
                BlockDisplay link = links.get(i);
                link.setInterpolationDelay(0);
                link.setTransformation(pose);
            }
        }
    }
}
