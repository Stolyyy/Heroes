package me.stolyy.heroes.ability.kit.deadpool;

import io.papermc.paper.datacomponent.DataComponentTypes;
import me.stolyy.heroes.ability.AbilityType;
import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.game.GameManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.HeroManager;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.physics.Interactions;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.AbstractDisplayBuilder;
import me.stolyy.heroes.vfx.effect.ItemDisplayBuilder;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Sticky Grenade (the secondary with the deagles out). He throws a sticky that latches onto the first enemy it
 * touches; {@code fuse} seconds later it blows ({@code damage}, {@code blast_radius}). Miss and it sticks to the
 * wall or floor as a mine that waits {@code mine_time} seconds.
 *
 * <p><b>Shoot it</b>: a deagle bullet passing within {@code shoot_radius} of it sets it off on the spot, harder
 * ({@code shot_damage}, {@code shot_blast_radius}).
 *
 * <p><b>Hot Potato</b>: whoever it's stuck to can pass it on by jabbing (melee-hitting) anyone - Redpool included.
 * The fuse keeps running. If it goes off on Redpool himself, whoever handed it to him gets the credit.
 */
public class StickyGrenade extends BaseAbility {
    private static final Key GRENADE_MODEL = Key.key("minecraft", "deadpool_grenade");
    /** Who's carrying a grenade right now (any Redpool's). */
    private static final Map<UUID, Nade> CARRIED = new ConcurrentHashMap<>();
    /** Heroes whose jabs we already listen to (their event bus is per-hero and has no remove). */
    private static final Set<Hero> LISTENING = Collections.newSetFromMap(new WeakHashMap<>());

    private final double throwSpeed, gravity, hitRadius, shootRadius;
    private final int fuseTicks, mineTicks, flightTicks, passGapTicks;
    private final double blastRadius, verticalKnockback, shotDamage, shotKnockback, shotBlastRadius;
    private final float scale;
    private final SoundEffect throwSound, stickSound, beepSound, blastSound, passSound;
    private final List<Nade> nades = new ArrayList<>();

    public StickyGrenade(ConfigurationSection config, HeroSkin skin) {
        super(config, skin, AbilityType.SECONDARY);
        this.throwSpeed = Configs.requireDouble(this.config, "throw_speed");
        this.gravity = Configs.requireDouble(this.config, "gravity");
        this.hitRadius = Configs.requireDouble(this.config, "hit_radius");
        this.shootRadius = Configs.requireDouble(this.config, "shoot_radius");
        this.fuseTicks = ticks("fuse");
        this.mineTicks = ticks("mine_time");
        this.flightTicks = ticks("max_flight_time");
        this.passGapTicks = ticks("pass_delay");
        this.blastRadius = Configs.requireDouble(this.config, "blast_radius");
        this.verticalKnockback = Configs.requireDouble(this.config, "vertical_knockback");
        this.shotDamage = Configs.requireDouble(this.config, "shot_damage");
        this.shotKnockback = Configs.requireDouble(this.config, "shot_knockback");
        this.shotBlastRadius = Configs.requireDouble(this.config, "shot_blast_radius");
        this.scale = (float) Configs.requireDouble(this.config, "scale");
        this.throwSound = SoundEffect.optional(this.config, "visuals.throw_sound");
        this.stickSound = SoundEffect.optional(this.config, "visuals.stick_sound");
        this.beepSound = SoundEffect.optional(this.config, "visuals.beep_sound");
        this.blastSound = SoundEffect.optional(this.config, "visuals.blast_sound");
        this.passSound = SoundEffect.optional(this.config, "visuals.pass_sound");
    }

    private int ticks(String key) {
        return Math.max(1, (int) Math.round(Configs.requireDouble(this.config, key) * 20));
    }

    @Override
    public void perform(Hero hero) {
        Controller c = hero.getController();
        if (c == null || c.getEntity() == null) return;
        listenToJabs(hero);
        Location eye = c.getEyeLocation();
        Vector dir = eye.getDirection().normalize();
        nades.add(new Nade(hero, eye.clone().add(dir.clone().multiply(0.6)).add(0, -0.15, 0), dir.multiply(throwSpeed)));
        c.getEntity().swingOffHand();
        throwSound.play(eye, c);
    }

    // ------------------------------------------------------------------ hot potato

    /** Jabs from anyone carrying a grenade pass it on. */
    private static void listenToJabs(@Nullable Hero h) {
        if (h == null || !LISTENING.add(h)) return;
        Controller hc = h.getController();
        if (hc == null || hc.getUniqueId() == null) return;
        UUID id = hc.getUniqueId();
        h.getEventBus().onJabHit(victim -> {
            Nade n = CARRIED.get(id);
            if (n != null) n.pass(victim);
        });
    }

    // ------------------------------------------------------------------ shooting it

    /** A deagle bullet went down this line: any of his grenades near it go off. */
    void shotFired(Hero hero, Location start, Vector dir, double range) {
        if (nades.isEmpty()) return;
        Vector d = dir.clone().normalize();
        for (Nade n : List.copyOf(nades)) {
            if (n.gone) continue;
            Vector to = n.pos.clone().subtract(start.toVector());
            double t = to.dot(d);
            if (t < 0 || t > range) continue;
            double miss = to.clone().subtract(d.clone().multiply(t)).length();
            if (miss > shootRadius) continue;
            RayTraceResult wall = start.getWorld().rayTraceBlocks(start, d, Math.max(0.05, t - 0.3), FluidCollisionMode.NEVER, true);
            if (wall != null) continue; // something solid in the way
            n.explode(true);
        }
    }

    // ------------------------------------------------------------------ the grenade

    private final class Nade {
        private enum State { FLYING, ON_PLAYER, ON_SURFACE }

        private final Hero hero;
        private final World world;
        private final ItemDisplay display;
        private Vector pos, vel;
        private State state = State.FLYING;
        private int age, fuseLeft, lifeLeft, passReadyAt;
        private @Nullable LivingEntity carrier;
        private @Nullable LivingEntity lastPasser;
        private boolean gone;

        Nade(Hero hero, Location from, Vector vel) {
            this.hero = hero;
            this.world = from.getWorld();
            this.pos = from.toVector();
            this.vel = vel;
            ItemStack item = new ItemStack(Material.STICK);
            item.setData(DataComponentTypes.ITEM_MODEL, GRENADE_MODEL);
            this.display = ItemDisplayBuilder.create(from)
                    .item(item)
                    .scale(scale)
                    .teleportDuration(1)
                    .interpolationDuration(1)
                    .spawn();
        }

        /** True once it's gone. */
        boolean tick() {
            if (gone) return true;
            if (!display.isValid()) {
                remove();
                return true;
            }
            age++;
            switch (state) {
                case FLYING -> tickFlying();
                case ON_PLAYER -> tickCarried();
                case ON_SURFACE -> {
                    if (--lifeLeft <= 0) fizzle();
                    else if (age % 20 == 0) world.spawnParticle(Particle.DUST, pos.toLocation(world), 2, 0.05, 0.05, 0.05, 0,
                            new Particle.DustOptions(org.bukkit.Color.RED, 0.8f));
                }
            }
            if (!gone) AbstractDisplayBuilder.follow(display, pos.toLocation(world), new Vector(0, 0, 1), 0, age * 0.3f);
            return gone;
        }

        private void tickFlying() {
            Controller c = hero.getController();
            LivingEntity me = c != null ? c.getEntity() : null;
            Location at = pos.toLocation(world);
            for (LivingEntity v : Hitbox.sphere(at, hitRadius).exclude(me).excludeTeammates(me).get()) {
                if (!v.isValid() || v.isDead()) continue;
                stickTo(v, null);
                return;
            }
            double len = vel.length();
            if (len > 1.0E-6) {
                RayTraceResult wall = world.rayTraceBlocks(at, vel.clone().normalize(), len + 0.1, FluidCollisionMode.NEVER, true);
                if (wall != null) {
                    pos = wall.getHitPosition().subtract(vel.clone().normalize().multiply(0.1));
                    state = State.ON_SURFACE;
                    lifeLeft = mineTicks;
                    stickSound.play(pos.toLocation(world));
                    return;
                }
            }
            pos.add(vel);
            vel.setY(vel.getY() - gravity);
            if (age % 2 == 0) world.spawnParticle(Particle.SMOKE, at, 1, 0, 0, 0, 0);
            if (age > flightTicks || pos.getY() < world.getMinHeight() - 10) fizzle();
        }

        private void stickTo(LivingEntity v, @Nullable LivingEntity from) {
            if (carrier != null) CARRIED.remove(carrier.getUniqueId(), this);
            boolean first = state != State.ON_PLAYER;
            state = State.ON_PLAYER;
            carrier = v;
            lastPasser = from;
            if (first) fuseLeft = fuseTicks;
            passReadyAt = Bukkit.getCurrentTick() + passGapTicks;
            CARRIED.put(v.getUniqueId(), this);
            listenToJabs(HeroManager.getHero(v));
            pos = chest(v).toVector();
            stickSound.play(chest(v));
            if (v instanceof Player p) {
                p.sendActionBar(Component.text("STICKY GRENADE ON YOU - JAB SOMEONE TO PASS IT!", NamedTextColor.RED).decorate(TextDecoration.BOLD));
            }
        }

        /** The carrier jabbed someone: it's theirs now. */
        void pass(LivingEntity to) {
            if (gone || state != State.ON_PLAYER || carrier == null || to == null || !to.isValid() || to.isDead()) return;
            if (to.getUniqueId().equals(carrier.getUniqueId())) return;
            if (Bukkit.getCurrentTick() < passReadyAt) return;
            if (CARRIED.containsKey(to.getUniqueId())) return; // they've already got one
            LivingEntity from = carrier;
            stickTo(to, from);
            passSound.play(chest(to));
            world.spawnParticle(Particle.CRIT, chest(to), 10, 0.2, 0.3, 0.2, 0.2);
            if (from instanceof Player p) p.sendActionBar(Component.text("Passed it!", NamedTextColor.GREEN));
        }

        private void tickCarried() {
            LivingEntity v = carrier;
            Hero vh = v != null ? HeroManager.getHero(v) : null;
            if (v == null || !v.isValid() || v.isDead() || (vh != null && vh.isRespawning())) {
                explode(false); // goes off where they were
                return;
            }
            pos = chest(v).toVector();
            fuseLeft--;
            int beepEvery = fuseLeft > fuseTicks / 2 ? 10 : 4;
            if (fuseLeft % beepEvery == 0) {
                beepSound.play(pos.toLocation(world));
                world.spawnParticle(Particle.DUST, pos.toLocation(world), 3, 0.05, 0.05, 0.05, 0,
                        new Particle.DustOptions(org.bukkit.Color.RED, 1.2f));
            }
            if (fuseLeft <= 0) explode(false);
        }

        void explode(boolean shot) {
            if (gone) return;
            Location at = pos.toLocation(world);
            double r = shot ? shotBlastRadius : blastRadius;
            double dmg = shot ? shotDamage : damage;
            double kb = shot ? shotKnockback : knockback;
            Controller c = hero.getController();
            LivingEntity me = c != null ? c.getEntity() : null;
            for (LivingEntity v : Hitbox.sphere(at, r).get()) {
                if (!v.isValid() || v.isDead()) continue;
                if (me != null && v.getUniqueId().equals(me.getUniqueId())) {
                    // His own grenade only hurts him if it was handed back to him.
                    LivingEntity passer = lastPasser;
                    boolean onHim = carrier != null && carrier.getUniqueId().equals(me.getUniqueId());
                    if (!onHim || passer == null || !passer.isValid()) continue;
                    Interactions.on(passer, me).abilityName(getName()).damage(dmg).knockback(kb)
                            .verticalKnockback(verticalKnockback).fromLocation(at).execute();
                    continue;
                }
                if (me == null || !GameManager.canTarget(me, v)) continue;
                hit(hero, v).damage(dmg).knockback(kb).verticalKnockback(verticalKnockback).fromLocation(at).execute();
            }
            world.spawnParticle(shot ? Particle.EXPLOSION_EMITTER : Particle.EXPLOSION, at, 1, 0, 0, 0, 0);
            world.spawnParticle(Particle.LARGE_SMOKE, at, 12, 0.4, 0.4, 0.4, 0.05);
            blastSound.play(at, c);
            if (shot && c != null) c.sendActionBar(Component.text("SHOT IT!", NamedTextColor.GOLD).decorate(TextDecoration.BOLD));
            remove();
        }

        private void fizzle() {
            world.spawnParticle(Particle.SMOKE, pos.toLocation(world), 6, 0.1, 0.1, 0.1, 0.02);
            remove();
        }

        void remove() {
            gone = true;
            if (carrier != null) CARRIED.remove(carrier.getUniqueId(), this);
            if (display.isValid()) display.remove();
        }
    }

    private static Location chest(LivingEntity e) {
        return e.getLocation().add(0, e.getHeight() * 0.6, 0);
    }

    // ------------------------------------------------------------------ ticking and cleanup

    @Override
    protected void onTick(Hero hero) {
        if (nades.isEmpty()) return;
        Iterator<Nade> it = nades.iterator();
        while (it.hasNext()) {
            if (it.next().tick()) it.remove();
        }
    }

    @Override
    public boolean isIndependent() {
        return !nades.isEmpty(); // a grenade already stuck to someone still goes off if he's knocked out
    }

    @Override
    public void onOwnerLost(Hero hero) {
        super.onOwnerLost(hero);
        for (Nade n : nades) n.remove();
        nades.clear();
    }
}
