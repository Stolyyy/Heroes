package me.stolyy.heroes.ability.kit.deadpool;

import me.stolyy.heroes.ability.kit.KitStatus;
import me.stolyy.heroes.ability.template.ActiveAbility;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.mechanics.StatusEffects;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.physics.Interactions;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.CosmeticManager;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.AbstractDisplayBuilder;
import me.stolyy.heroes.vfx.effect.ItemBuilder;
import me.stolyy.heroes.vfx.effect.ItemDisplayBuilder;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Maximum Effort (Deadpool's ult with the katana in the bag): the deagles go away and he draws both katanas
 * ({@code katana_texture}, one in each hand) for {@code active_duration}. Right-click slashes instead of shooting -
 * at most every {@code slash_interval}, alternating blades - a sweep in front of him ({@code slash_range} long,
 * {@code slash_arc} wide at the end) for {@code damage}/{@code knockback}, lunging him forward {@code lunge}. Like
 * Double Tap: catch the same enemy with one blade and then the other within {@code double_slash_window} and that
 * slash does {@code double_slash_bonus} more damage and {@code double_slash_knockback_bonus} more knockback. He moves
 * x{@code speed_multiplier} while the blades are out, and the action bar counts the time down.
 *
 * <p><b>Block</b> (hold Shift, instead of Gun Kick): he crosses the blades. Hits from in front of him (within
 * {@code block_arc} degrees of where he's facing) deal x{@code block_damage_multiplier} damage and
 * x{@code block_knockback_multiplier} knockback, with a clang and sparks. He moves at x{@code block_speed} and can't
 * slash while he holds it.
 *
 * <p><b>Katana Throw</b> (the secondary, instead of the bag; every {@code throw_cooldown}): he throws the off-hand
 * blade, spinning, along his aim ({@code throw_speed}, out to {@code throw_range}). The first enemy it hits takes
 * {@code throw_damage} and is skewered - carried along with it up to {@code carry_distance}. Drive them into a wall
 * and they're pinned there for {@code pin_time} ({@code pin_damage} more); no wall, and they're dropped with
 * {@code carry_release_knockback}. A blade that hits a wall sticks for {@code stick_time}. Then it flies back to his
 * hand ({@code return_speed}), cutting anyone on the way ({@code return_damage}). Until he catches it he has one
 * blade - no Double Slash.
 */
public class DualKatanas extends ActiveAbility implements DeadpoolUlt.Picked, Interactions.HitInterceptor {
    private static final Particle.DustOptions GOLD = new Particle.DustOptions(Color.fromRGB(255, 200, 40), 1.1f);
    private final Object speedKey = new Object(), blockKey = new Object();

    private final String katanaTexture;
    private final int slashTicks;
    private final double slashRange, slashArc, lunge, doubleBonus, doubleKbBonus, speedMult;
    private final long doubleWindowMs;
    private final double blockDamageMult, blockKnockbackMult, blockArcCos, blockSpeed;
    private final SoundEffect slashSound, doubleSound, sheatheSound, blockSound, guardSound;
    // Katana Throw
    private final int throwCooldownTicks, pinTicks, stickTicks;
    private final double throwSpeed, throwRange, throwRadius, throwDamage, carryDistance, carryReleaseKnockback;
    private final double pinDamage, returnSpeed, returnDamage;
    private final float throwScale;
    private final SoundEffect throwSound, pinSound, catchSound;
    private @Nullable Thrown thrown;
    private int throwReadyAt;

    private final Runnable[] armed = new Runnable[1];
    private final Map<UUID, Long> rightHits = new HashMap<>(), leftHits = new HashMap<>();
    private @Nullable LivingEntity self;
    private boolean rightNext = true, blocking;
    private int lastSlashTick = Integer.MIN_VALUE / 2;
    private int age;

    public DualKatanas(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.katanaTexture = Configs.requireString(this.config, "katana_texture");
        this.slashTicks = Math.max(1, (int) Math.round(Configs.requireDouble(this.config, "slash_interval") * 20));
        this.slashRange = Configs.requireDouble(this.config, "slash_range");
        this.slashArc = Configs.requireDouble(this.config, "slash_arc");
        this.lunge = Configs.requireDouble(this.config, "lunge");
        this.doubleWindowMs = (long) (Configs.requireDouble(this.config, "double_slash_window") * 1000);
        this.doubleBonus = Configs.requireDouble(this.config, "double_slash_bonus");
        this.doubleKbBonus = Configs.requireDouble(this.config, "double_slash_knockback_bonus");
        this.speedMult = Configs.requireDouble(this.config, "speed_multiplier");
        this.blockDamageMult = Configs.requireDouble(this.config, "block_damage_multiplier");
        this.blockKnockbackMult = Configs.requireDouble(this.config, "block_knockback_multiplier");
        this.blockArcCos = Math.cos(Math.toRadians(Configs.requireDouble(this.config, "block_arc")));
        this.blockSpeed = Configs.requireDouble(this.config, "block_speed");
        this.slashSound = SoundEffect.optional(this.config, "visuals.slash_sound");
        this.doubleSound = SoundEffect.optional(this.config, "visuals.double_slash_sound");
        this.sheatheSound = SoundEffect.optional(this.config, "visuals.sheathe_sound");
        this.blockSound = SoundEffect.optional(this.config, "visuals.block_sound");
        this.guardSound = SoundEffect.optional(this.config, "visuals.guard_sound");
        this.throwCooldownTicks = (int) Math.round(Configs.requireDouble(this.config, "throw_cooldown") * 20);
        this.throwSpeed = Configs.requireDouble(this.config, "throw_speed");
        this.throwRange = Configs.requireDouble(this.config, "throw_range");
        this.throwRadius = Configs.requireDouble(this.config, "throw_radius");
        this.throwDamage = Configs.requireDouble(this.config, "throw_damage");
        this.throwScale = (float) Configs.requireDouble(this.config, "throw_scale");
        this.carryDistance = Configs.requireDouble(this.config, "carry_distance");
        this.carryReleaseKnockback = Configs.requireDouble(this.config, "carry_release_knockback");
        this.pinTicks = Math.max(1, (int) Math.round(Configs.requireDouble(this.config, "pin_time") * 20));
        this.pinDamage = Configs.requireDouble(this.config, "pin_damage");
        this.stickTicks = Math.max(1, (int) Math.round(Configs.requireDouble(this.config, "stick_time") * 20));
        this.returnSpeed = Configs.requireDouble(this.config, "return_speed");
        this.returnDamage = Configs.requireDouble(this.config, "return_damage");
        this.throwSound = SoundEffect.optional(this.config, "visuals.throw_sound");
        this.pinSound = SoundEffect.optional(this.config, "visuals.pin_sound");
        this.catchSound = SoundEffect.optional(this.config, "visuals.catch_sound");
    }

    // ------------------------------------------------------------------ Katana Throw

    /** The off-hand blade is out of his hand (thrown, stuck, or coming back). */
    private boolean bladeAway() {
        return thrown != null;
    }

    /** The throw is ready: the blade's in his hand and the cooldown's done. */
    boolean throwReady() {
        return isActive() && thrown == null && Bukkit.getCurrentTick() >= throwReadyAt;
    }

    /** The secondary with the blades out. False if it didn't go. */
    boolean throwKatana(Hero hero) {
        if (!throwReady() || blocking) return false;
        Controller c = hero.getController();
        LivingEntity me = c != null ? c.getEntity() : null;
        if (me == null || hero.isRespawning() || hero.status().blocks(StatusEffects.Restriction.ABILITIES)) return false;
        Location eye = c.getEyeLocation();
        Vector dir = eye.getDirection().normalize();
        thrown = new Thrown(hero, eye.clone().add(dir.clone().multiply(0.8)).add(0, -0.2, 0), dir);
        throwReadyAt = Bukkit.getCurrentTick() + throwCooldownTicks;
        EntityEquipment eq = me.getEquipment();
        if (eq != null) eq.setItemInOffHand(null); // that hand's empty now
        me.swingOffHand();
        throwSound.play(eye, c);
        return true;
    }

    private ItemStack katanaItem(Hero hero) {
        return ItemBuilder.from(Material.STICK)
                .name(Component.text("Katana"))
                .unbreakable(true)
                .modelData(hero.getName(), katanaTexture, CosmeticManager.resolvedHeldSkin(hero))
                .build();
    }

    /** The thrown blade: out, carrying a skewered enemy, stuck (in a wall or a pinned enemy), or coming back. */
    private final class Thrown {
        private enum Phase { OUT, CARRY, STUCK, BACK }

        private final Hero hero;
        private final ItemDisplay display;
        private final World world;
        private final Vector dir;
        private Vector pos;
        private Phase phase = Phase.OUT;
        private double travelled, carried;
        private int stuckLeft;
        private float spin;
        private @Nullable LivingEntity skewered;
        private final java.util.Set<UUID> cutOnReturn = new java.util.HashSet<>();

        Thrown(Hero hero, Location from, Vector dir) {
            this.hero = hero;
            this.world = from.getWorld();
            this.dir = dir.clone();
            this.pos = from.toVector();
            this.display = ItemDisplayBuilder.create(from)
                    .item(katanaItem(hero))
                    .scale(throwScale)
                    .teleportDuration(1)
                    .interpolationDuration(1)
                    .oriented(dir, 0)
                    .spawn();
        }

        /** True once it's back in his hand. */
        boolean tick() {
            Controller c = hero.getController();
            LivingEntity me = c != null ? c.getEntity() : null;
            if (me == null || !display.isValid()) {
                remove();
                return true;
            }
            switch (phase) {
                case OUT -> tickOut(me, c);
                case CARRY -> tickCarry(me, c);
                case STUCK -> {
                    if (skewered != null && skewered.isValid()) pos = chest(skewered).toVector(); // stays in the pinned enemy
                    if (--stuckLeft <= 0) phase = Phase.BACK;
                }
                case BACK -> {
                    if (tickBack(me, c)) return true;
                }
            }
            if (phase != Phase.STUCK) spin += 0.9f;
            AbstractDisplayBuilder.follow(display, pos.toLocation(world), phase == Phase.BACK ? toward(me).multiply(-1) : dir, 0, spin);
            return false;
        }

        private void tickOut(LivingEntity me, Controller c) {
            double step = Math.min(throwSpeed, throwRange - travelled);
            Location at = pos.toLocation(world);
            for (LivingEntity v : Hitbox.sphere(at, throwRadius).exclude(me).excludeTeammates(me).get()) {
                if (!v.isValid() || v.isDead()) continue;
                hit(hero, v).damage(throwDamage).knockback(0).execute();
                world.spawnParticle(Particle.DUST, chest(v), 14, 0.2, 0.3, 0.2, 0, BagOfTricks.BLOOD);
                slashSound.play(chest(v), c);
                skewered = v;
                carried = 0;
                phase = Phase.CARRY;
                return;
            }
            var wall = world.rayTraceBlocks(at, dir, Math.max(0.05, step), FluidCollisionMode.NEVER, true, PASS_BARRIERS);
            if (wall != null) {
                pos = wall.getHitPosition().subtract(dir.clone().multiply(0.2));
                stick(stickTicks);
                world.spawnParticle(Particle.CRIT, pos.toLocation(world), 8, 0.1, 0.1, 0.1, 0.2);
                pinSound.play(pos.toLocation(world));
                return;
            }
            pos.add(dir.clone().multiply(step));
            travelled += step;
            if (travelled >= throwRange - 1.0E-6) phase = Phase.BACK;
        }

        /** Carrying a skewered enemy: into a wall and they're pinned there. */
        private void tickCarry(LivingEntity me, Controller c) {
            LivingEntity v = skewered;
            if (v == null || !v.isValid() || v.isDead()) {
                skewered = null;
                phase = Phase.BACK;
                return;
            }
            Location mid = chest(v);
            var wall = world.rayTraceBlocks(mid, dir, throwSpeed + v.getWidth() * 0.5 + 0.1, FluidCollisionMode.NEVER, true, PASS_BARRIERS);
            if (wall != null) {
                pin(v, c);
                return;
            }
            if (carried >= carryDistance) { // no wall: they drop off the blade
                hit(hero, v).knockback(carryReleaseKnockback).direction(dir).execute();
                skewered = null;
                phase = Phase.BACK;
                return;
            }
            if (me.getWorld() == v.getWorld()) Interactions.applyVelocity(v, dir.clone().multiply(throwSpeed));
            v.setFallDistance(0);
            carried += throwSpeed;
            pos = mid.toVector().add(dir.clone().multiply(0.3));
        }

        private void pin(LivingEntity v, Controller c) {
            Interactions.applyVelocity(v, new Vector());
            StatusEffects.applyTo(v, KitStatus.timed("pin", pinTicks / 20.0), pinKey, hero, null);
            hit(hero, v).damage(pinDamage).knockback(0).execute();
            Location mid = chest(v);
            pos = mid.toVector();
            world.spawnParticle(Particle.DUST, mid, 24, 0.25, 0.35, 0.25, 0, BagOfTricks.BLOOD_DARK);
            world.spawnParticle(Particle.CRIT, mid, 12, 0.2, 0.3, 0.2, 0.3);
            pinSound.play(mid);
            if (c != null) c.sendActionBar(Component.text("PINNED!", NamedTextColor.RED).decorate(TextDecoration.BOLD));
            stick(pinTicks);
        }

        private void stick(int ticks) {
            phase = Phase.STUCK;
            stuckLeft = ticks;
        }

        /** Flies back to his hand, cutting anyone in the way. True when he's caught it. */
        private boolean tickBack(LivingEntity me, Controller c) {
            skewered = null;
            Vector to = chest(me).toVector().subtract(pos);
            double dist = to.length();
            if (dist <= Math.max(1.2, returnSpeed)) {
                caught(me, c);
                return true;
            }
            pos.add(to.multiply(Math.min(returnSpeed, dist) / dist));
            for (LivingEntity v : Hitbox.sphere(pos.toLocation(world), throwRadius).exclude(me).excludeTeammates(me).get()) {
                if (!cutOnReturn.add(v.getUniqueId())) continue;
                hit(hero, v).damage(returnDamage).knockback(0.4).direction(to.clone().normalize()).execute();
                world.spawnParticle(Particle.DUST, chest(v), 8, 0.2, 0.3, 0.2, 0, BagOfTricks.BLOOD);
            }
            return false;
        }

        private void caught(LivingEntity me, Controller c) {
            remove();
            catchSound.play(me.getLocation(), c);
            EntityEquipment eq = me.getEquipment();
            if (eq != null && isActive()) eq.setItemInOffHand(katanaItem(hero));
        }

        private Vector toward(LivingEntity me) {
            Vector d = chest(me).toVector().subtract(pos);
            return d.lengthSquared() > 1.0E-6 ? d.normalize() : dir.clone();
        }

        void remove() {
            if (display.isValid()) display.remove();
        }
    }

    private static final java.util.function.Predicate<org.bukkit.block.Block> PASS_BARRIERS =
            b -> b.getType() != Material.BARRIER && b.getType() != Material.LIGHT;
    private final Object pinKey = new Object();

    private static Location chest(LivingEntity e) {
        return e.getLocation().add(0, e.getHeight() * 0.6, 0);
    }

    @Override
    public long ultLengthMs() {
        return windupMs + activeDuration;
    }

    @Override
    protected void onActivate(Hero hero) {
        Controller c = hero.getController();
        self = c.getEntity();
        rightHits.clear();
        leftHits.clear();
        rightNext = true;
        blocking = false;
        age = 0;
        thrown = null;
        throwReadyAt = 0; // the throw's ready straight away
        hero.getAttributes().addSpeedMultiplier(c, speedKey, speedMult);
        armed[0] = () -> slash(hero);
        hero.setPrimaryOverride(armed[0]);
        Interactions.addInterceptor(this);
        showKatanas(hero);
        c.sendTitle(Component.text("MAXIMUM EFFORT", NamedTextColor.RED).decorate(TextDecoration.BOLD), Component.empty(), 2, 18, 6);
    }

    @Override
    protected void onActiveTick(Hero hero) {
        age++;
        hero.setPrimaryOverride(armed[0]); // right-click stays a slash for the whole ult
        if (thrown != null && thrown.tick()) thrown = null;
        if (age % 10 == 0) showKatanas(hero); // a respawn or regrow rebuilds the hands
        Controller c = hero.getController();
        if (c == null || c.getEntity() == null) return;
        setBlocking(hero, c, c.isSneaking() && !hero.isRespawning());
        if (blocking && age % 4 == 0) { // the crossed blades
            Location front = c.getEyeLocation().add(c.getEyeLocation().getDirection().multiply(0.8)).add(0, -0.4, 0);
            front.getWorld().spawnParticle(Particle.ELECTRIC_SPARK, front, 2, 0.15, 0.15, 0.15, 0.01);
        }
        if (age % 2 == 0) {
            double left = getCooldownObject().getActiveTimeRemaining() / 1000.0;
            c.sendActionBar(Component.text("Maximum Effort - " + String.format("%.1f", left) + "s"
                    + (blocking ? "  [BLOCKING]" : ""), NamedTextColor.RED));
        }
    }

    private void setBlocking(Hero hero, Controller c, boolean on) {
        if (on == blocking) return;
        blocking = on;
        if (on) {
            hero.getAttributes().addSpeedMultiplier(c, blockKey, blockSpeed);
            guardSound.play(c.getLocation(), c);
        } else {
            hero.getAttributes().removeSpeedModifier(c, blockKey);
        }
    }

    /** Hits on him from the front while he blocks are cut down. */
    @Override
    public boolean intercept(Interactions.InteractionBuilder hit) {
        LivingEntity me = self;
        if (!isActive() || !blocking || me == null || !hit.victim().getUniqueId().equals(me.getUniqueId())) return false;
        Vector facing = me.getLocation().getDirection().setY(0);
        Vector toAttacker = hit.attacker().getLocation().toVector().subtract(me.getLocation().toVector()).setY(0);
        if (facing.lengthSquared() < 1.0E-6 || toAttacker.lengthSquared() < 1.0E-6) return false;
        if (facing.normalize().dot(toAttacker.normalize()) < blockArcCos) return false; // from the side or behind
        hit.damage(hit.damageAmount() * blockDamageMult)
                .knockback(hit.knockbackAmount() * blockKnockbackMult)
                .verticalKnockback(hit.verticalKnockbackAmount() * blockKnockbackMult);
        Location front = me.getEyeLocation().add(toAttacker.normalize().multiply(0.7)).add(0, -0.3, 0);
        World w = front.getWorld();
        w.spawnParticle(Particle.CRIT, front, 10, 0.15, 0.15, 0.15, 0.3);
        w.spawnParticle(Particle.ELECTRIC_SPARK, front, 8, 0.1, 0.1, 0.1, 0.15);
        blockSound.play(front);
        return false; // it still lands - just a lot weaker
    }

    /** Both blades out: the main hand's model, and a second katana in the off hand. */
    private void showKatanas(Hero hero) {
        Controller c = hero.getController();
        if (c == null || c.getEntity() == null || hero.isRespawning()) return;
        CosmeticManager.setHeldModel(hero, katanaTexture);
        EntityEquipment eq = c.getEntity().getEquipment();
        if (eq != null) eq.setItemInOffHand(bladeAway() ? null : katanaItem(hero)); // empty while it's thrown
    }

    /** Right-click while the blades are out. */
    private void slash(Hero hero) {
        if (!isActive()) return;
        hero.setPrimaryOverride(armed[0]); // the override is one-shot: keep it armed
        if (blocking) return; // blades crossed
        int now = Bukkit.getCurrentTick();
        if (now - lastSlashTick < slashTicks) return; // holding right-click swings at a steady rate
        if (hero.isRespawning() || hero.status().blocks(StatusEffects.Restriction.ABILITIES)) return;
        Controller c = hero.getController();
        LivingEntity me = c != null ? c.getEntity() : null;
        if (me == null) return;
        lastSlashTick = now;
        boolean oneBlade = bladeAway(); // the other one's been thrown: right blade only, no Double Slash
        boolean right = oneBlade || rightNext;
        if (!oneBlade) rightNext = !rightNext;

        Location eye = c.getEyeLocation();
        Vector dir = eye.getDirection().normalize();
        World w = eye.getWorld();
        // The lunge.
        Vector flat = dir.clone().setY(0);
        if (flat.lengthSquared() > 1.0E-6 && lunge > 0) {
            Vector v = c.getVelocity();
            Vector push = flat.normalize().multiply(lunge);
            c.setVelocity(new Vector(push.getX(), Math.max(v.getY(), 0.05), push.getZ()));
        }
        if (right) me.swingMainHand();
        else me.swingOffHand();

        long ms = System.currentTimeMillis();
        Map<UUID, Long> mine = right ? rightHits : leftHits, other = right ? leftHits : rightHits;
        for (LivingEntity v : Hitbox.cone(eye, dir, slashArc, slashRange).exclude(me).excludeTeammates(me).get()) {
            UUID id = v.getUniqueId();
            Long otherAt = other.get(id);
            boolean dbl = !oneBlade && otherAt != null && ms - otherAt <= doubleWindowMs;
            hit(hero, v).damage(damage + (dbl ? doubleBonus : 0)).knockback(knockback + (dbl ? doubleKbBonus : 0))
                    .direction(dir).execute();
            Location chest = v.getLocation().add(0, v.getHeight() * 0.6, 0);
            w.spawnParticle(Particle.DUST, chest, 10, 0.2, 0.3, 0.2, 0, BagOfTricks.BLOOD);
            if (dbl) {
                other.remove(id); // the pair is spent
                doubleSound.play(chest, c);
                w.spawnParticle(Particle.SWEEP_ATTACK, chest, 2, 0.25, 0.25, 0.25, 0);
                w.spawnParticle(Particle.DUST, chest, 12, 0.3, 0.3, 0.3, 0, GOLD);
            } else {
                mine.put(id, ms);
            }
        }
        // The swing: a sweep across the arc, from the side of the blade swinging.
        Vector side = new Vector(-dir.getZ(), 0, dir.getX());
        if (side.lengthSquared() < 1.0E-6) side = new Vector(1, 0, 0);
        side.normalize().multiply(right ? -1 : 1); // his right-hand side, or his left
        for (int i = -1; i <= 1; i++) {
            Location p = eye.clone().add(dir.clone().multiply(slashRange * 0.55)).add(side.clone().multiply(i * slashArc * 0.35)).add(0, -0.3, 0);
            w.spawnParticle(Particle.SWEEP_ATTACK, p, 1, 0, 0, 0, 0);
        }
        slashSound.play(eye, c);
    }

    @Override
    protected void onDeactivate(Hero hero) {
        if (thrown != null) thrown.remove(); // a pin it made runs out on its own
        thrown = null;
        Interactions.removeInterceptor(this);
        hero.clearPrimaryOverride();
        Controller c = hero.getController();
        if (c != null) {
            hero.getAttributes().removeSpeedModifier(c, speedKey);
            hero.getAttributes().removeSpeedModifier(c, blockKey);
            if (c.getEntity() != null) {
                EntityEquipment eq = c.getEntity().getEquipment();
                if (eq != null) eq.setItemInOffHand(null);
                sheatheSound.play(c.getLocation(), c);
            }
        }
        blocking = false;
        self = null;
        rightHits.clear();
        leftHits.clear();
        hero.findAbility(TwinDeagles.class).ifPresent(TwinDeagles::resync); // deagles back out
    }
}
