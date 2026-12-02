package me.stolyy.heroes.ability.kit.gravyjones;

import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.ability.Ability;
import me.stolyy.heroes.ability.kit.gravyjones.PowderKegs;
import me.stolyy.heroes.ability.template.ActiveAbility;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.game.GameManager;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.physics.Interactions;
import me.stolyy.heroes.physics.Targeting;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.AbstractDisplayBuilder;
import me.stolyy.heroes.vfx.effect.BlockDisplayBuilder;
import me.stolyy.heroes.vfx.effect.ItemDisplayBuilder;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Release the Kraken (smash). Up to {@code tentacles} giant tentacles, placed one at a time: the first
 * bursts out of the ground where he is looking when he casts it, and each press of the ult key
 * after that raises the next one where he's looking ({@code place_interval} apart). Unplaced ones are
 * lost when the Kraken ends. They fight on their own: each one hunts the nearest enemy in its reach, grabs them,
 * lifts them high and slams them into the ground, then goes hunting again. Their bodies are real
 * hitboxes - anyone a tentacle swings through gets shoved.
 *
 * <p>With {@code barrel_throw}, a tentacle with nobody in grab reach pulls one of his powder kegs out
 * of the sea for anyone within {@code barrel_range} and lobs it at them ({@code barrel_windup}, flying about
 * {@code barrel_speed} blocks a tick sideways), at most every {@code barrel_interval} per tentacle. The keg blows the
 * moment it touches an enemy ({@code barrel_explode_on_contact}); otherwise it lands as one of his kegs with
 * {@code barrel_hp} HP - one shot sets it off, and it chains with the rest.
 */
public class Kraken extends ActiveAbility {
    private enum State { RISING, IDLE, REACH, LIFT, SLAM, RECOVER, WINDUP, SINKING }

    private final int tentacleCount, segmentsPer, placeIntervalTicks;
    private final double length, range, baseScale, tipScale, bodyWidth, grabRadius;
    private int placed, sincePlace; // tentacles raised this ult, ticks since the last one
    private final double grabDamage, slamDamage, slamKnockback, slamLift, slamSplash, swipeDamage, swipeKnockback;
    private final int reachTicks, liftTicks, recoverTicks, riseTicks;
    private final long swipeGraceMs;
    private final boolean barrelThrow, barrelContact;
    private final double barrelRange, barrelSpeed;
    private final int barrelIntervalTicks, barrelWindupTicks, barrelHp;
    private final List<Material> blocks = new ArrayList<>();
    private final Material tipBlock;
    private final SoundEffect emergeSound, grabSound, slamSound, sinkSound, barrelSound;

    private final List<Tentacle> tentacles = new ArrayList<>();
    private final Set<UUID> held = new HashSet<>();
    private World world;
    private int age;
    private boolean ending;

    public Kraken(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        tentacleCount = Math.max(1, Configs.requireInt(this.config, "tentacles"));
        segmentsPer = Math.max(4, Configs.requireInt(this.config, "segments"));
        placeIntervalTicks = (int) Math.round(Configs.requireDouble(this.config, "place_interval") * 20);
        length = Configs.requireDouble(this.config, "length");
        range = Configs.requireDouble(this.config, "range");
        baseScale = Configs.requireDouble(this.config, "base_scale");
        tipScale = Configs.requireDouble(this.config, "tip_scale");
        bodyWidth = Configs.requireDouble(this.config, "body_width");
        grabRadius = Configs.requireDouble(this.config, "grab_radius");
        grabDamage = Configs.requireDouble(this.config, "grab_damage");
        slamDamage = Configs.requireDouble(this.config, "slam_damage");
        slamKnockback = Configs.requireDouble(this.config, "slam_knockback");
        slamLift = Configs.requireDouble(this.config, "slam_vertical_knockback");
        slamSplash = Configs.requireDouble(this.config, "slam_splash_radius");
        swipeDamage = Configs.requireDouble(this.config, "swipe_damage");
        swipeKnockback = Configs.requireDouble(this.config, "swipe_knockback");
        swipeGraceMs = (long) (Configs.requireDouble(this.config, "swipe_grace") * 1000);
        reachTicks = (int) Math.round(Configs.requireDouble(this.config, "reach_time") * 20);
        liftTicks = (int) Math.round(Configs.requireDouble(this.config, "lift_time") * 20);
        recoverTicks = (int) Math.round(Configs.requireDouble(this.config, "recover_time") * 20);
        riseTicks = Math.max(1, (int) Math.round(Configs.requireDouble(this.config, "rise_time") * 20));
        barrelThrow = this.config.getBoolean("barrel_throw", false);
        barrelRange = barrelThrow ? Configs.requireDouble(this.config, "barrel_range") : 0;
        barrelSpeed = barrelThrow ? Configs.requireDouble(this.config, "barrel_speed") : 1;
        barrelIntervalTicks = barrelThrow ? (int) Math.round(Configs.requireDouble(this.config, "barrel_interval") * 20) : 0;
        barrelWindupTicks = barrelThrow ? Math.max(1, (int) Math.round(Configs.requireDouble(this.config, "barrel_windup") * 20)) : 1;
        barrelHp = barrelThrow ? Configs.requireInt(this.config, "barrel_hp") : 1;
        barrelContact = barrelThrow && Configs.requireBoolean(this.config, "barrel_explode_on_contact");
        for (String entry : this.config.getStringList("segment_blocks")) {
            String[] parts = entry.split(":");
            Material m = Material.matchMaterial(parts[0].trim());
            if (m == null || !m.isBlock()) continue;
            int w = 1;
            if (parts.length > 1) {
                try { w = Math.max(0, Integer.parseInt(parts[1].trim())); } catch (NumberFormatException ignored) { w = 1; }
            }
            for (int i = 0; i < w; i++) blocks.add(m);
        }
        if (blocks.isEmpty()) blocks.add(Material.DARK_PRISMARINE);
        Material tip = Material.matchMaterial(this.config.getString("tip_block", "SEA_LANTERN"));
        tipBlock = tip != null && tip.isBlock() ? tip : Material.SEA_LANTERN;
        emergeSound = SoundEffect.optional(this.config, "visuals.emerge_sound");
        grabSound = SoundEffect.optional(this.config, "visuals.grab_sound");
        slamSound = SoundEffect.optional(this.config, "visuals.slam_sound");
        sinkSound = SoundEffect.optional(this.config, "visuals.sink_sound");
        barrelSound = SoundEffect.optional(this.config, "visuals.barrel_sound");
    }

    // ------------------------------------------------------------------ cast / end

    @Override
    protected void onActivate(Hero hero) {
        Controller c = hero.getController();
        LivingEntity self = c.getEntity();
        world = self.getWorld();
        age = 0;
        ending = false;
        held.clear();
        placed = 0;
        place(hero); // the first one comes up where he's looking right away
    }

    /** Ult key again while it's up: raise the next tentacle where he's looking. */
    @Override
    protected boolean canRecast(Hero hero) {
        return isActive() && placed < tentacleCount;
    }

    @Override
    protected boolean tryRecast(Hero hero) {
        if (sincePlace >= placeIntervalTicks) place(hero);
        return true;
    }

    private void place(Hero hero) {
        if (placed >= tentacleCount) return;
        Controller c = hero.getController();
        Location base = aimGround(c);
        emergeSound.play(base, c);
        tentacles.add(new Tentacle(base, placed * 1.7 + ThreadLocalRandom.current().nextDouble(0, 1)));
        placed++;
        sincePlace = 0;
        int left = tentacleCount - placed;
        c.sendActionBar(Component.text(left > 0 ? left + (left == 1 ? " tentacle" : " tentacles") + " left - ult key to raise one where you look"
                : "All tentacles up", TextColor.color(0x5EE6C8)));
    }

    /** Where he's aiming, dropped to the ground (or the ground under him if he aims at the sky). */
    private Location aimGround(Controller c) {
        Location eye = c.getEyeLocation();
        RayTraceResult r = world.rayTraceBlocks(eye, eye.getDirection(), range, FluidCollisionMode.NEVER, true,
                b -> b.getType() != Material.BARRIER && b.getType() != Material.LIGHT);
        Location at = r != null ? r.getHitPosition().toLocation(world) : eye.clone().add(eye.getDirection().multiply(range));
        return ground(at.add(0, 0.5, 0));
    }

    private Location ground(Location from) {
        RayTraceResult r = world.rayTraceBlocks(from.clone().add(0, 2, 0), new Vector(0, -1, 0), 30, FluidCollisionMode.NEVER, true,
                b -> b.getType() != Material.BARRIER && b.getType() != Material.LIGHT);
        if (r == null) return from.clone();
        return r.getHitPosition().toLocation(world);
    }

    @Override
    protected void onActiveTick(Hero hero) {
        age++;
        sincePlace++;
        Controller c = hero.getController();
        LivingEntity self = c.getEntity();
        if (self == null) return;
        // Bots can't press the key again: they raise the rest on their own, one a second.
        if (placed < tentacleCount && !Interactions.isRealPlayer(self) && sincePlace >= 20) place(hero);
        List<LivingEntity> enemies = enemies(self);
        for (Tentacle t : tentacles) t.tick(hero, self, enemies);
    }

    @Override
    protected void onAlwaysTick(Hero hero) {
        if (!ending) return;
        boolean any = false;
        for (Tentacle t : tentacles) any |= !t.tickSink();
        if (!any) {
            tentacles.clear();
            ending = false;
        }
    }

    @Override
    protected void onDeactivate(Hero hero) {
        held.clear();
        if (tentacles.isEmpty()) return;
        for (Tentacle t : tentacles) t.beginSink();
        ending = true;
        Controller c = hero.getController();
        if (c != null && !tentacles.isEmpty()) sinkSound.play(tentacles.get(0).base, c);
    }

    @Override
    protected void onActiveDeath(Hero hero) {
        removeAll();
    }

    @Override
    protected void onActiveOwnerLost(Hero hero) {
        removeAll();
    }

    private void removeAll() {
        for (Tentacle t : tentacles) t.remove();
        tentacles.clear();
        held.clear();
        ending = false;
    }

    // ------------------------------------------------------------------ targets

    private List<LivingEntity> enemies(LivingEntity self) {
        List<LivingEntity> out = new ArrayList<>();
        if (GameManager.getEntityGame(self) != null) {
            for (LivingEntity e : Targeting.enemies(self, true)) if (e.getWorld().equals(self.getWorld())) out.add(e);
            return out;
        }
        for (Entity e : self.getNearbyEntities(64, 64, 64)) {
            if (e instanceof LivingEntity le && PracticeManager.isDummy(le) && GameManager.canTarget(self, le)) out.add(le);
        }
        return out;
    }

    // ------------------------------------------------------------------ one tentacle

    private final class Tentacle {
        final Location base;
        final Vector baseV;
        final double phase;
        final BlockDisplay[] segs; // invisible now - they're just the body's points; the skin is what shows
        final me.stolyy.heroes.vfx.effect.TentacleSkin skin;
        final float[] scales;
        final Map<UUID, Long> swiped = new HashMap<>();
        State state = State.RISING;
        int stateAge;
        Vector tip;           // where the tip is now
        Vector tipGoal;       // where it's heading
        LivingEntity target;  // reaching for / holding (or throwing a keg at)
        Vector slamPoint;
        double grown;         // 0..1 length factor (rising and sinking)
        int barrelWait;       // ticks until this one can throw another keg
        ItemDisplay heldKeg;  // the keg in its tip while it winds up

        Tentacle(Location base, double phase) {
            this.base = base;
            this.baseV = base.toVector();
            this.phase = phase;
            this.segs = new BlockDisplay[segmentsPer];
            this.scales = new float[segmentsPer];
            ThreadLocalRandom rng = ThreadLocalRandom.current();
            for (int i = 0; i < segmentsPer; i++) {
                double t = i / (double) (segmentsPer - 1);
                scales[i] = (float) (baseScale + (tipScale - baseScale) * t);
                Material m = i == segmentsPer - 1 ? tipBlock : blocks.get(rng.nextInt(blocks.size()));
                segs[i] = BlockDisplayBuilder.create(base)
                        .block(Material.AIR) // the textured tentacle below is what you see
                        .scale(scales[i])
                        .translation(-scales[i] / 2, -scales[i] / 2, -scales[i] / 2)
                        .brightness(m == tipBlock ? 15 : 11, 15)
                        .teleportDuration(1)
                        .persistent(false)
                        .spawn();
            }
            skin = new me.stolyy.heroes.vfx.effect.TentacleSkin(base, 12);
            tip = baseV.clone();
            tipGoal = idleTip();
            // The ground bursts where it comes up.
            Block under = base.clone().add(0, -0.3, 0).getBlock();
            Material groundMat = under.getType().isAir() ? Material.DIRT : under.getType();
            world.spawnParticle(Particle.BLOCK, base.clone().add(0, 0.3, 0), 40, 0.8, 0.2, 0.8, 0.25, groundMat.createBlockData());
            world.spawnParticle(Particle.SPLASH, base.clone().add(0, 0.5, 0), 40, 0.6, 0.3, 0.6, 0);
            world.spawnParticle(Particle.BUBBLE_POP, base.clone().add(0, 0.5, 0), 15, 0.6, 0.4, 0.6, 0.05);
        }

        Vector up() { return new Vector(0, 1, 0); }

        Vector idleTip() {
            double sway = age * 0.06 + phase;
            return baseV.clone().add(up().multiply(length * 0.82))
                    .add(new Vector(Math.cos(sway), 0, Math.sin(sway)).multiply(length * 0.28));
        }

        void set(State s) {
            state = s;
            stateAge = 0;
        }

        void tick(Hero hero, LivingEntity self, List<LivingEntity> enemies) {
            stateAge++;
            if (barrelWait > 0) barrelWait--;
            switch (state) {
                case RISING -> {
                    grown = Math.min(1.0, stateAge / (double) riseTicks);
                    tipGoal = idleTip();
                    if (grown >= 1.0) set(State.IDLE);
                }
                case IDLE -> {
                    grown = 1.0;
                    tipGoal = idleTip();
                    LivingEntity prey = nearest(enemies);
                    if (prey != null) {
                        target = prey;
                        set(State.REACH);
                    } else if (barrelThrow && barrelWait <= 0) {
                        LivingEntity far = barrelTarget(enemies);
                        if (far != null) startWindup(hero, far);
                    }
                }
                case WINDUP -> {
                    if (!valid(target)) {
                        dropHeldKeg();
                        target = null;
                        set(State.RECOVER);
                        break;
                    }
                    // Rears back away from them, the keg in its tip.
                    tipGoal = baseV.clone().add(up().multiply(length * 0.9)).subtract(horizontalAway(target).multiply(length * 0.35));
                    if (heldKeg != null && heldKeg.isValid()) heldKeg.teleport(AbstractDisplayBuilder.canonical(tip.toLocation(world).add(0, -0.4, 0)));
                    if (stateAge >= barrelWindupTicks) throwBarrel(hero);
                }
                case REACH -> {
                    if (!valid(target) || held.contains(target.getUniqueId()) || stateAge > reachTicks
                            || target.getLocation().toVector().distance(baseV) > length + 1.5) {
                        target = null;
                        set(State.RECOVER);
                        break;
                    }
                    tipGoal = center(target);
                    if (tip.distance(center(target)) <= grabRadius) grab(hero);
                }
                case LIFT -> {
                    if (!valid(target)) {
                        release();
                        set(State.RECOVER);
                        break;
                    }
                    Vector away = horizontalAway(target);
                    tipGoal = baseV.clone().add(up().multiply(length * 0.95)).add(away.clone().multiply(1.2));
                    carry();
                    if (stateAge >= liftTicks) {
                        slamPoint = ground(baseV.clone().add(away.multiply(length * 0.6)).toLocation(world)).toVector();
                        set(State.SLAM);
                    }
                }
                case SLAM -> {
                    if (!valid(target)) {
                        release();
                        set(State.RECOVER);
                        break;
                    }
                    tipGoal = slamPoint.clone().add(new Vector(0, 0.6, 0));
                    carry();
                    if (tip.distance(tipGoal) < 1.2 || stateAge > 8) slam(hero, self, enemies);
                }
                case RECOVER -> {
                    tipGoal = idleTip();
                    if (stateAge >= recoverTicks) set(State.IDLE);
                }
                default -> { }
            }
            double follow = state == State.SLAM ? 0.5 : state == State.REACH ? 0.35 : 0.2;
            tip.add(tipGoal.clone().subtract(tip).multiply(follow));
            Vector[] pts = render();
            swipe(hero, self, enemies, pts);
            ambience(pts);
        }

        /** Returns true when fully sunk (and removed). */
        boolean tickSink() {
            if (state != State.SINKING) return true;
            stateAge++;
            grown = Math.max(0, grown - 1.0 / Math.max(1, riseTicks));
            tip.add(baseV.clone().subtract(tip).multiply(0.15));
            render();
            if (grown <= 0.02) {
                world.spawnParticle(Particle.SPLASH, base.clone().add(0, 0.5, 0), 25, 0.6, 0.2, 0.6, 0);
                remove();
                return true;
            }
            return false;
        }

        void beginSink() {
            release();
            dropHeldKeg();
            set(State.SINKING);
        }

        /** Someone out of grab reach but in throwing range - the nearest one. */
        private LivingEntity barrelTarget(List<LivingEntity> enemies) {
            LivingEntity best = null;
            double bestD = barrelRange * barrelRange;
            double reach2 = (length + 0.5) * (length + 0.5);
            for (LivingEntity e : enemies) {
                if (!valid(e) || held.contains(e.getUniqueId())) continue;
                double d = e.getLocation().toVector().distanceSquared(baseV);
                if (d <= reach2 || d >= bestD) continue;
                bestD = d;
                best = e;
            }
            return best;
        }

        /** Pulls one of Gravy's kegs out of the sea and rears back to throw it. */
        private void startWindup(Hero hero, LivingEntity at) {
            PowderKegs kegs = hero.findAbility(PowderKegs.class).orElse(null);
            if (kegs == null) {
                barrelWait = barrelIntervalTicks;
                return;
            }
            target = at;
            set(State.WINDUP);
            heldKeg = ItemDisplayBuilder.create(tip.toLocation(world))
                    .modelData(kegs.kegModel(), hero.getSkin().getId())
                    .scale(0.8f)
                    .teleportDuration(1)
                    .spawn();
            world.spawnParticle(Particle.SPLASH, tip.toLocation(world), 20, 0.4, 0.4, 0.4, 0);
        }

        /** Lobs the keg so it comes down on them. */
        private void throwBarrel(Hero hero) {
            PowderKegs kegs = hero.findAbility(PowderKegs.class).orElse(null);
            Location from = tip.toLocation(world);
            dropHeldKeg();
            if (kegs != null && valid(target)) {
                Vector d = target.getLocation().toVector().subtract(from.toVector());
                double horizontal = Math.sqrt(d.getX() * d.getX() + d.getZ() * d.getZ());
                double ticks = Math.max(8, horizontal / Math.max(0.1, barrelSpeed));
                double g = kegs.throwGravity();
                // Kegs fall g faster every tick, before they move: y(T) = vy*T - g*T(T+1)/2.
                Vector v = new Vector(d.getX() / ticks, d.getY() / ticks + g * (ticks + 1) / 2, d.getZ() / ticks);
                kegs.lob(hero, from, v, barrelHp, barrelContact);
                barrelSound.play(from, hero.getController());
                tipGoal = baseV.clone().add(up().multiply(length * 0.7)).add(horizontalAway(target).multiply(length * 0.5)); // the follow-through
            }
            barrelWait = barrelIntervalTicks;
            target = null;
            set(State.RECOVER);
        }

        private void dropHeldKeg() {
            if (heldKeg != null && heldKeg.isValid()) heldKeg.remove();
            heldKeg = null;
        }

        private LivingEntity nearest(List<LivingEntity> enemies) {
            LivingEntity best = null;
            double bestD = (length + 0.5) * (length + 0.5);
            for (LivingEntity e : enemies) {
                if (!valid(e) || held.contains(e.getUniqueId())) continue;
                double d = e.getLocation().toVector().distanceSquared(baseV);
                if (d < bestD) {
                    bestD = d;
                    best = e;
                }
            }
            return best;
        }

        private boolean valid(LivingEntity e) {
            return e != null && e.isValid() && !e.isDead() && e.getWorld().equals(world);
        }

        private Vector center(LivingEntity e) {
            return e.getLocation().toVector().add(new Vector(0, e.getHeight() * 0.55, 0));
        }

        private Vector horizontalAway(LivingEntity e) {
            Vector v = e.getLocation().toVector().subtract(baseV).setY(0);
            if (v.lengthSquared() < 1.0E-4) v = new Vector(Math.cos(phase), 0, Math.sin(phase));
            return v.normalize();
        }

        private void grab(Hero hero) {
            held.add(target.getUniqueId());
            hit(hero, target).damage(grabDamage).execute();
            grabSound.play(target.getLocation(), hero.getController());
            world.spawnParticle(Particle.SPLASH, target.getLocation().add(0, 1, 0), 25, 0.4, 0.5, 0.4, 0);
            set(State.LIFT);
        }

        /** The held enemy is dragged along with the tip. */
        private void carry() {
            Vector to = tip.clone().subtract(center(target));
            Interactions.applyVelocity(target, to.multiply(0.6));
            target.setFallDistance(0);
        }

        private void slam(Hero hero, LivingEntity self, List<LivingEntity> enemies) {
            Location at = slamPoint.toLocation(world);
            slamSound.play(at, hero.getController());
            Block under = at.clone().add(0, -0.3, 0).getBlock();
            Material groundMat = under.getType().isAir() ? Material.STONE : under.getType();
            world.spawnParticle(Particle.EXPLOSION, at, 1, 0, 0, 0, 0);
            world.spawnParticle(Particle.BLOCK, at.clone().add(0, 0.3, 0), 50, 1.0, 0.2, 1.0, 0.3, groundMat.createBlockData());
            world.spawnParticle(Particle.SPLASH, at.clone().add(0, 0.5, 0), 60, 1.2, 0.4, 1.2, 0);
            hit(hero, target).damage(slamDamage).knockback(slamKnockback).verticalKnockback(slamLift).fromLocation(baseV.toLocation(world)).execute();
            for (LivingEntity e : enemies) {
                if (e == target || !valid(e) || e.getLocation().distanceSquared(at) > slamSplash * slamSplash) continue;
                hit(hero, e).damage(slamDamage * 0.4).knockback(slamKnockback * 0.5).fromLocation(at).execute();
            }
            release();
            set(State.RECOVER);
        }

        private void release() {
            if (target != null) held.remove(target.getUniqueId());
            target = null;
        }

        /** Lays the segments out from the base to the tip: a curve that bows up and sways like it's alive. */
        Vector[] render() {
            double g = Math.max(0.02, grown);
            Vector p0 = baseV.clone();
            Vector reachTip = tip.clone().subtract(p0);
            double maxLen = length * g;
            if (reachTip.length() > maxLen) reachTip.normalize().multiply(maxLen);
            Vector p2 = p0.clone().add(reachTip);
            Vector p1 = p0.clone().add(up().multiply(maxLen * 0.6));
            Vector chord = p2.clone().subtract(p0);
            Vector bend = chord.clone().crossProduct(up());
            if (bend.lengthSquared() < 1.0E-4) bend = new Vector(1, 0, 0);
            bend.normalize();
            Vector pp1 = p1, pp2 = p2, pbend = bend;
            skin.lay(world, t -> {
                double u = 1 - t;
                Vector p = p0.clone().multiply(u * u).add(pp1.clone().multiply(2 * u * t)).add(pp2.clone().multiply(t * t));
                return p.add(pbend.clone().multiply(Math.sin(age * 0.22 + phase + t * 5.5) * 0.45 * t));
            }, chord);
            Vector[] pts = new Vector[segs.length];
            for (int i = 0; i < segs.length; i++) {
                double t = (i + 1) / (double) segs.length;
                double u = 1 - t;
                Vector p = p0.clone().multiply(u * u).add(p1.clone().multiply(2 * u * t)).add(p2.clone().multiply(t * t));
                double wiggle = Math.sin(age * 0.22 + phase + t * 5.5) * 0.45 * t;
                p.add(bend.clone().multiply(wiggle));
                pts[i] = p;
                BlockDisplay d = segs[i];
                if (d != null && d.isValid()) d.teleport(p.toLocation(world));
            }
            return pts;
        }

        /** The tentacle's body is solid: anyone it swings through is shoved away from it. */
        private void swipe(Hero hero, LivingEntity self, List<LivingEntity> enemies, Vector[] pts) {
            if (swipeDamage <= 0 && swipeKnockback <= 0) return;
            long now = System.currentTimeMillis();
            Vector prev = baseV;
            for (LivingEntity e : enemies) {
                if (!valid(e) || held.contains(e.getUniqueId())) continue;
                Long last = swiped.get(e.getUniqueId());
                if (last != null && now - last < swipeGraceMs) continue;
                Vector c = center(e);
                Vector a = prev;
                for (Vector b : pts) {
                    if (distanceToSegment(c, a, b) <= bodyWidth) {
                        swiped.put(e.getUniqueId(), now);
                        hit(hero, e).damage(swipeDamage).knockback(swipeKnockback).fromLocation(b.toLocation(world)).execute();
                        world.spawnParticle(Particle.SPLASH, c.toLocation(world), 15, 0.3, 0.4, 0.3, 0);
                        break;
                    }
                    a = b;
                }
            }
        }

        private void ambience(Vector[] pts) {
            if (age % 3 == 0) {
                Vector p = pts[ThreadLocalRandom.current().nextInt(pts.length)];
                world.spawnParticle(Particle.FALLING_WATER, p.toLocation(world), 2, 0.2, 0.2, 0.2, 0);
            }
            if (age % 5 == 0) {
                world.spawnParticle(Particle.SPLASH, base.clone().add(0, 0.3, 0), 6, 0.6, 0.1, 0.6, 0);
                world.spawnParticle(Particle.DUST, pts[pts.length - 1].toLocation(world), 2, 0.15, 0.15, 0.15, 0,
                        new Particle.DustOptions(Color.fromRGB(120, 230, 210), 1.2f));
            }
        }

        void remove() {
            for (BlockDisplay d : segs) if (d != null && d.isValid()) d.remove();
            skin.remove();
            dropHeldKeg();
        }
    }

    private static double distanceToSegment(Vector p, Vector a, Vector b) {
        Vector ab = b.clone().subtract(a);
        double len2 = ab.lengthSquared();
        if (len2 < 1.0E-9) return p.distance(a);
        double t = Math.max(0, Math.min(1, p.clone().subtract(a).dot(ab) / len2));
        return p.distance(a.clone().add(ab.multiply(t)));
    }
}
