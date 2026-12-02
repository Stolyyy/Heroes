package me.stolyy.heroes.ability.kit.deadpool;

import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.HeroStats;
import me.stolyy.heroes.hero.mechanics.DoubleJump;
import me.stolyy.heroes.physics.Interactions;
import me.stolyy.heroes.physics.WallDetection;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;

/**
 * Deadpool's mobility: normal double jumps, plus parkour.
 *
 * <p><b>Wall grab</b>: moving into a wall in mid-air grabs it - he stops falling and slides down at
 * {@code slide_speed}, for up to {@code grab_time}. Shift lets go. The Parkour card's key (F) switches it to
 * <i>hold-Shift</i> mode instead: hold Shift against a wall to grab, let go of Shift to drop. <b>Wall jump</b>: jump while grabbing (or
 * while just touching a wall in the air) to kick away from it ({@code wall_jump_push}, {@code wall_jump_lift}),
 * bent by your aim ({@code wall_jump_steer}). {@code wall_jumps} per trip through the air - they don't spend his
 * double jumps - and after one he can't grab again for {@code regrab_delay}. Barriers aren't walls.
 * As Not Dead Yet's head there's no parkour, just the ult's {@code head_double_jumps} per trip through the air.
 */
public class DeadpoolParkour extends DoubleJump {
    private static final Object GRAVITY_KEY = new Object();
    private static final BlockFace[] SIDES = {BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST};

    private final int grabTicks, maxWallJumps, regrabTicks;
    private final double slideSpeed, push, lift, steer;
    private final SoundEffect grabSound, wallJumpSound;

    private boolean grabbing;
    private final boolean shiftMode = true; // holding Shift against a wall in mid-air grabs it
    private @Nullable BlockFace wall; // direction from him to the wall
    private int grabAge, wallJumpsUsed, regrabWait, headJumpsUsed;

    public DeadpoolParkour(HeroStats.JumpStats stats, ConfigurationSection config) {
        super(stats);
        this.grabTicks = (int) Math.round(Configs.requireDouble(config, "grab_time") * 20);
        this.slideSpeed = Configs.requireDouble(config, "slide_speed");
        this.maxWallJumps = Configs.requireInt(config, "wall_jumps");
        this.push = Configs.requireDouble(config, "wall_jump_push");
        this.lift = Configs.requireDouble(config, "wall_jump_lift");
        this.steer = Configs.requireDouble(config, "wall_jump_steer");
        this.regrabTicks = (int) Math.round(Configs.requireDouble(config, "regrab_delay") * 20);
        this.grabSound = SoundEffect.optional(config, "grab_sound");
        this.wallJumpSound = SoundEffect.optional(config, "wall_jump_sound");
    }

    /**
     * In hold-Shift mode, Shift against a wall in mid-air is a grab - the Gun Kick stays out of the way then.
     */
    boolean shiftGrabs(Hero hero) {
        if (!shiftMode) return false;
        LivingEntity self = hero.getController() != null ? hero.getController().getEntity() : null;
        return self != null && !WallDetection.isGrounded(self) && touchingWall(self) != null;
    }

    private static boolean headless(Hero hero) {
        return NotDeadYet.of(hero).map(NotDeadYet::isHeadless).orElse(false);
    }

    private static int headJumps(Hero hero) {
        return NotDeadYet.of(hero).map(NotDeadYet::headDoubleJumps).orElse(0);
    }

    @Override
    public void tick(Hero hero) {
        Controller c = hero.getController();
        LivingEntity self = c != null ? c.getEntity() : null;
        if (self == null) return;
        if (regrabWait > 0) regrabWait--;
        if (hero.isRespawning()) {
            release(hero, 0);
            return;
        }
        if (headless(hero)) {
            release(hero, 0);
            if (headJumpsUsed < headJumps(hero)) c.setAllowFlight(true); // so Space reaches us for the head's jump
            return;
        }
        headJumpsUsed = 0;
        if (grabbing) {
            tickGrab(hero, c, self);
            return;
        }
        if (WallDetection.isGrounded(self)) return;
        BlockFace face = touchingWall(self);
        if (face == null) return;
        if (wallJumpsUsed < maxWallJumps) c.setAllowFlight(true); // so Space reaches us for a wall jump
        // Bots never steer into walls on purpose, so only real players grab.
        if (regrabWait > 0 || !Interactions.isRealPlayer(self)) return;
        boolean grab = shiftMode ? c.isSneaking() : !c.isSneaking() && pressingInto(c, face);
        if (grab) startGrab(hero, c, face);
    }

    /** WASD, turned into the world, pointing at the wall. */
    private static boolean pressingInto(Controller c, BlockFace face) {
        Vector axes = c.getMovementAxes();
        if (axes.getX() == 0 && axes.getZ() == 0) return false;
        double yaw = Math.toRadians(c.getLocation().getYaw());
        Vector forward = new Vector(-Math.sin(yaw), 0, Math.cos(yaw));
        Vector right = new Vector(-Math.cos(yaw), 0, -Math.sin(yaw));
        Vector input = forward.multiply(axes.getZ()).add(right.multiply(axes.getX())).normalize();
        return input.getX() * face.getModX() + input.getZ() * face.getModZ() > 0.3;
    }

    private void startGrab(Hero hero, Controller c, BlockFace face) {
        grabbing = true;
        wall = face;
        grabAge = 0;
        hero.getAttributes().addGravityMultiplier(c, GRAVITY_KEY, 0.0);
        c.setVelocity(new Vector(0, -slideSpeed, 0));
        c.setAllowFlight(true);
        Location at = c.getLocation();
        grabSound.play(at, c);
        dust(at, face, 10, 1.0);
    }

    private void tickGrab(Hero hero, Controller c, LivingEntity self) {
        grabAge++;
        BlockFace face = touchingWall(self);
        boolean letGo = shiftMode ? !c.isSneaking() : c.isSneaking();
        if (WallDetection.isGrounded(self) || letGo || face == null || grabAge > grabTicks) {
            release(hero, face == null ? 0 : regrabTicks);
            return;
        }
        wall = face;
        c.setFallDistance(0);
        c.setAllowFlight(true);
        c.setVelocity(new Vector(0, -slideSpeed, 0));
        if (grabAge % 3 == 0) dust(c.getLocation(), face, 2, 0.4);
    }

    private static void dust(Location at, BlockFace face, int count, double y) {
        Block block = at.getBlock().getRelative(face);
        if (block.getType().isAir()) return;
        at.getWorld().spawnParticle(Particle.BLOCK, at.clone().add(face.getModX() * 0.35, y, face.getModZ() * 0.35),
                count, 0.1, 0.3, 0.1, block.getBlockData());
    }

    private void release(Hero hero, int regrab) {
        if (regrab > 0) regrabWait = regrab;
        if (!grabbing) return;
        grabbing = false;
        wall = null;
        Controller c = hero.getController();
        if (c != null) hero.getAttributes().removeGravityModifier(c, GRAVITY_KEY);
    }

    private boolean canWallJump(Hero hero) {
        if (wallJumpsUsed >= maxWallJumps || headless(hero)) return false;
        if (grabbing) return true;
        LivingEntity self = hero.getController().getEntity();
        return !WallDetection.isGrounded(self) && touchingWall(self) != null;
    }

    @Override
    public boolean canJump(Hero hero) {
        if (headless(hero)) return headJumpsUsed < headJumps(hero);
        return canWallJump(hero) || super.canJump(hero);
    }

    @Override
    protected boolean executeJump(Hero hero) {
        if (headless(hero)) { // a head's double jump: a normal one, counted on its own
            headJumpsUsed++;
            applyVelocity(hero);
            playEffects(hero);
            hero.triggerDoubleJump();
            return true;
        }
        if (!canWallJump(hero)) return super.executeJump(hero);
        Controller c = hero.getController();
        LivingEntity self = c.getEntity();
        BlockFace face = grabbing && wall != null ? wall : touchingWall(self);
        if (face == null) return super.executeJump(hero);

        Vector away = new Vector(-face.getModX(), 0, -face.getModZ());
        Vector look = c.getLocation().getDirection().setY(0);
        if (look.lengthSquared() > 1.0E-6) {
            look.normalize();
            double into = look.dot(away);
            if (into < 0) look.subtract(away.clone().multiply(2 * into)); // aiming into the wall bounces off it
        }
        Vector horizontal = away.clone().add(look.multiply(steer));
        if (horizontal.lengthSquared() < 1.0E-6) horizontal = away.clone();
        Vector velocity = horizontal.normalize().multiply(push).setY(lift);

        release(hero, regrabTicks);
        wallJumpsUsed++;
        c.setVelocity(velocity);
        c.setFallDistance(0);
        c.setAllowFlight(true);
        Location at = c.getLocation();
        wallJumpSound.play(at, c);
        dust(at, face, 12, 0.6);
        at.getWorld().spawnParticle(Particle.CLOUD, at.clone().add(0, 0.3, 0), 6, 0.2, 0.2, 0.2, 0.03);
        hero.triggerDoubleJump();
        return true;
    }

    /** The wall side his hitbox is pressed against, or null. Barriers don't count. */
    private static @Nullable BlockFace touchingWall(LivingEntity self) {
        BoundingBox box = self.getBoundingBox();
        World world = self.getWorld();
        for (BlockFace face : SIDES) {
            BoundingBox probe = box.clone().shift(face.getModX() * 0.08, 0, face.getModZ() * 0.08).expand(0, -0.25, 0);
            if (hitsWall(world, probe)) return face;
        }
        return null;
    }

    private static boolean hitsWall(World world, BoundingBox box) {
        for (int x = (int) Math.floor(box.getMinX()); x <= (int) Math.floor(box.getMaxX()); x++) {
            for (int y = (int) Math.floor(box.getMinY()); y <= (int) Math.floor(box.getMaxY()); y++) {
                for (int z = (int) Math.floor(box.getMinZ()); z <= (int) Math.floor(box.getMaxZ()); z++) {
                    Block block = world.getBlockAt(x, y, z);
                    if (block.isPassable() || block.getType() == Material.BARRIER) continue;
                    for (BoundingBox part : block.getCollisionShape().getBoundingBoxes()) {
                        if (part.shift(x, y, z).overlaps(box)) return true;
                    }
                }
            }
        }
        return false;
    }

    @Override
    public void onLand(Hero hero) {
        release(hero, 0);
        wallJumpsUsed = 0;
        headJumpsUsed = 0;
        super.onLand(hero);
    }

    @Override
    public void onDeath(Hero hero) {
        release(hero, 0);
        wallJumpsUsed = 0;
    }

    @Override
    public void onOwnerLost(Hero hero) {
        release(hero, 0);
        wallJumpsUsed = 0;
    }
}
