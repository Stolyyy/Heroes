package me.stolyy.heroes.ability.kit.pochita;

import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.HeroManager;
import me.stolyy.heroes.hero.mechanics.StatusEffects;
import me.stolyy.heroes.physics.Interactions;
import me.stolyy.heroes.physics.Targeting;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import me.stolyy.heroes.vfx.effect.VisualEffect;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Chain Tornado (SMASH, {@code type: chaintornado}), after Flush's archived Speed Force Tornado: a tornado of
 * chains rolls off along his aim for {@code active_duration}, turning slowly toward the nearest enemy. It pulls
 * enemies in, and whoever reaches the funnel is spun up it, cut, and launched after {@code hold_time}. A double
 * jump breaks free and keeps the tornado off them for {@code escape_time}. It goes on without him if he dies.
 */
public class ChainTornado extends BaseAbility {
    private static final double TURN = Math.PI * 2;
    // Funnel radius at the ground and at the top, as shares of the full radius.
    private static final double BASE_WIDTH = 0.35;
    private static final double TOP_WIDTH = 1.1;
    private static final double MAX_STEP = 3.0;

    private final double rollSpeed;
    private final double turnRadians;
    private final double height;
    private final double pullRadius;
    private final double pullStrength;
    private final double spinSpeed;
    private final double liftSpeed;
    private final int damageInterval;
    private final int holdTicks;
    private final int escapeTicks;
    private final double launchDamage;
    private final double launchVertical;

    private final BlockData linkBlock;
    private final float linkThickness;
    private final int strands;
    private final int linksPerStrand;
    private final double strandTurns;
    private final double strandSpin;
    private final int loopSoundInterval;
    private final SoundEffect activationSound;
    private final SoundEffect loopSound;
    private final SoundEffect hitSound;
    private final SoundEffect launchSound;
    private final VisualEffect funnelVisual;
    private final VisualEffect endVisual;

    private @Nullable Tornado tornado;

    public ChainTornado(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.rollSpeed = Configs.requireDouble(this.config, "roll_speed");
        this.turnRadians = Math.toRadians(Configs.requireDouble(this.config, "turn_deg_per_tick"));
        this.height = Configs.requireDouble(this.config, "height");
        this.pullRadius = Configs.requireDouble(this.config, "pull_radius");
        this.pullStrength = Configs.requireDouble(this.config, "pull_strength");
        this.spinSpeed = Configs.requireDouble(this.config, "spin_speed");
        this.liftSpeed = Configs.requireDouble(this.config, "lift_speed");
        this.damageInterval = ticks("damage_interval");
        this.holdTicks = ticks("hold_time");
        this.escapeTicks = ticks("escape_time");
        ConfigurationSection launch = Configs.requireSection(this.config, "launch");
        this.launchDamage = Configs.requireDouble(launch, "damage");
        this.launchVertical = Configs.requireDouble(launch, "vertical_knockback");

        ConfigurationSection display = Configs.requireSection(this.config, "visuals.chain_display");
        this.linkBlock = Material.valueOf(Configs.requireString(display, "block").toUpperCase()).createBlockData();
        this.linkThickness = (float) Configs.requireDouble(display, "thickness");
        this.strands = Configs.requireInt(display, "strands");
        this.linksPerStrand = Configs.requireInt(display, "links_per_strand");
        this.strandTurns = Configs.requireDouble(display, "turns");
        this.strandSpin = Math.toRadians(Configs.requireDouble(display, "spin_deg_per_tick"));
        this.loopSoundInterval = Configs.requireInt(this.config, "loop_sound_interval");
        this.activationSound = SoundEffect.optional(this.config, "visuals.activation_sound");
        this.loopSound = SoundEffect.optional(this.config, "visuals.loop_sound");
        this.hitSound = SoundEffect.optional(this.config, "visuals.hit_sound");
        this.launchSound = SoundEffect.optional(this.config, "visuals.launch_sound");
        this.funnelVisual = VisualEffect.optional(this.config, "visuals.funnel_visual");
        this.endVisual = VisualEffect.optional(this.config, "visuals.end_visual");
    }

    private int ticks(String key) {
        int ticks = (int) Math.round(Configs.requireDouble(this.config, key) * Heroes.TICKS_PER_SECOND);
        if (ticks < 1) throw new IllegalStateException("ChainTornado " + key + " must be at least one tick");
        return ticks;
    }

    @Override
    protected boolean canUse(Hero hero) {
        return tornado == null;
    }

    @Override
    public void perform(Hero hero) {
        Location feet = hero.getController().getLocation();
        double yaw = Math.toRadians(feet.getYaw());
        Vector ahead = new Vector(-Math.sin(yaw), 0, Math.cos(yaw));
        activationSound.play(feet, hero.getController());
        tornado = new Tornado(feet, ahead);
    }

    @Override
    protected void onTick(Hero hero) {
        if (tornado == null) return;
        Tornado active = tornado;
        // A launch that ended the game has already cleared it.
        if (active.tick(hero) && tornado == active) clear();
    }

    private void clear() {
        if (tornado == null) return;
        tornado.links.forEach(ChainLink::remove);
        tornado.links.clear();
        tornado = null;
    }

    @Override
    public boolean isIndependent() {
        return true;
    }

    @Override
    public void onOwnerLost(Hero hero) {
        super.onOwnerLost(hero);
        clear();
    }

    private final class Tornado {
        final World world;
        final Location base;
        final List<ChainLink> links = new ArrayList<>();
        /** Enemies in the funnel, with the age it caught them at. */
        final Map<UUID, Integer> caughtAt = new HashMap<>();
        /** Enemies it just launched, with the age it may catch them again at. */
        final Map<UUID, Integer> spared = new HashMap<>();
        Vector heading;
        int age;

        Tornado(Location start, Vector heading) {
            this.world = start.getWorld();
            this.base = floorUnder(start);
            this.heading = heading;
        }

        /** True when it is over. */
        boolean tick(Hero hero) {
            age++;
            LivingEntity self = hero.getController().getEntity();
            List<LivingEntity> enemies = Targeting.enemies(self, true).stream()
                    .filter(enemy -> enemy.getWorld().equals(world))
                    .filter(enemy -> PracticeManager.isWithinPracticeBounds(hero, enemy.getLocation()))
                    .toList();
            roll(hero, enemies);
            draw(hero);
            if (age % loopSoundInterval == 1) loopSound.play(base);

            boolean last = age * (long) Heroes.MS_PER_TICK >= activeDuration;
            for (LivingEntity enemy : enemies) {
                drag(hero, enemy, last);
                if (tornado != this) return true;
            }
            if (last) endVisual.play(base.clone().add(0, height / 2, 0));
            return last;
        }

        private void roll(Hero hero, List<LivingEntity> enemies) {
            Vector toward = null;
            double nearest = Double.MAX_VALUE;
            for (LivingEntity enemy : enemies) {
                Vector to = enemy.getLocation().subtract(base).toVector().setY(0);
                double distance = to.lengthSquared();
                if (distance < nearest) {
                    nearest = distance;
                    toward = to;
                }
            }
            if (toward != null && nearest > 1.0) {
                double angle = Math.atan2(heading.getZ() * toward.getX() - heading.getX() * toward.getZ(),
                        heading.dot(toward));
                heading.rotateAroundY(Math.clamp(angle, -turnRadians, turnRadians));
            }

            // Measured above a full block, so it climbs steps but turns back from walls.
            RayTraceResult wall = world.rayTraceBlocks(base.clone().add(0, 1.5, 0), heading, radius + rollSpeed,
                    FluidCollisionMode.NEVER, true);
            Location next = floorUnder(base.clone().add(heading.clone().multiply(rollSpeed)));
            if (wall != null || !PracticeManager.isWithinPracticeBounds(hero, next)) {
                heading.multiply(-1);
                return;
            }
            base.set(next.getX(), next.getY(), next.getZ());
        }

        /** The floor a little above or below {@code at}, or {@code at} itself over a gap, which it crosses. */
        private Location floorUnder(Location at) {
            RayTraceResult floor = at.getWorld().rayTraceBlocks(at.clone().add(0, 1.5, 0), new Vector(0, -1, 0),
                    1.5 + MAX_STEP, FluidCollisionMode.NEVER, true, block -> block.getType() != Material.BARRIER);
            return floor != null ? floor.getHitPosition().toLocation(at.getWorld()) : at.clone();
        }

        private void drag(Hero hero, LivingEntity enemy, boolean last) {
            UUID id = enemy.getUniqueId();
            Vector out = enemy.getLocation().subtract(base).toVector();
            double up = out.getY();
            double distance = out.setY(0).length();
            Hero victim = HeroManager.getHero(enemy);
            boolean free = distance > pullRadius || up < -1.5 || up > height + 1
                    || StatusEffects.isHeld(enemy)
                    || victim != null && victim.getMobility().jumpedWithin(escapeTicks)
                    || spared.getOrDefault(id, 0) > age;
            if (free) {
                caughtAt.remove(id);
                return;
            }
            if (distance > 1.0E-3) out.multiply(1 / distance);
            else out = heading.clone();

            if (distance > radius && !caughtAt.containsKey(id)) {
                if (last) return;
                Vector pull = out.clone().multiply(-pullStrength);
                Interactions.applyVelocity(enemy, pull.setY(Math.max(enemy.getVelocity().getY(), -0.4)));
                return;
            }

            int held = age - caughtAt.computeIfAbsent(id, k -> age);
            if (last || held >= holdTicks) {
                launch(hero, enemy, out);
                return;
            }
            if (held % damageInterval == 0) {
                hitSound.play(enemy.getEyeLocation(), hero.getController());
                hit(hero, enemy).damage(damage).execute();
                if (tornado != this) return;
            }
            // Round the funnel, back onto its wall, up it, and along with it.
            Vector velocity = new Vector(out.getZ(), 0, -out.getX()).multiply(spinSpeed)
                    .add(out.clone().multiply((radius * 0.7 - distance) * 0.4))
                    .add(heading.clone().multiply(rollSpeed));
            velocity.setY(up < height * 0.7 ? liftSpeed : 0.0);
            Interactions.applyVelocity(enemy, velocity);
            enemy.setFallDistance(0);
        }

        private void launch(Hero hero, LivingEntity enemy, Vector out) {
            caughtAt.remove(enemy.getUniqueId());
            spared.put(enemy.getUniqueId(), age + escapeTicks);
            launchSound.play(enemy.getLocation(), hero.getController());
            hit(hero, enemy)
                    .damage(launchDamage)
                    .knockback(knockback)
                    .verticalKnockback(launchVertical)
                    .direction(out)
                    .execute();
        }

        private void draw(Hero hero) {
            int index = 0;
            for (int strand = 0; strand < strands; strand++) {
                double phase = TURN * strand / strands - age * strandSpin;
                Vector from = onFunnel(0, phase);
                for (int i = 1; i <= linksPerStrand; i++) {
                    Vector to = onFunnel(i / (double) linksPerStrand, phase);
                    Vector along = to.clone().subtract(from);
                    Location at = base.clone().add(from);
                    if (index == links.size()) links.add(new ChainLink(at, linkBlock));
                    links.get(index++).place(at, along, linkThickness, (float) along.length());
                    from = to;
                }
            }
            funnelVisual.play(base.clone().add(0, height / 2, 0), heading, hero.getSkin().getId());
        }

        /** Offset from the base of the point {@code share} of the way up a strand. */
        private Vector onFunnel(double share, double phase) {
            double angle = phase - share * strandTurns * TURN;
            double width = radius * (BASE_WIDTH + (TOP_WIDTH - BASE_WIDTH) * share);
            return new Vector(Math.cos(angle) * width, share * height, Math.sin(angle) * width);
        }
    }
}
