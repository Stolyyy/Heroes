package me.stolyy.heroes.ability.kit.gravyjones;

import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.ability.template.ActiveAbility;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.game.GameManager;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.mechanics.StatusEffects;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.physics.Interactions;
import me.stolyy.heroes.physics.Targeting;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.AbstractDisplayBuilder;
import me.stolyy.heroes.vfx.effect.ItemDisplayBuilder;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import me.stolyy.heroes.vfx.effect.TentacleSkin;
import me.stolyy.heroes.util.GameConfigManager;
import org.bukkit.Color;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import me.stolyy.heroes.vfx.effect.VisualEffect;

/**
 * Let Loose the Kraken (SMASH). Up to {@code tentacles} giant tentacles raised one at a time where
 * Gravy is looking, spaced by {@code place_interval}: the first on activation and the rest on recast, or
 * with {@code primary_raises} every one on his primary button while the ult key only arms it. The active
 * time then starts over with the first one.
 * Each tentacle hunts the nearest enemy in reach, grabs and restricts them via its YAML
 * {@code status:} block, lifts them high, and slams them down. Its body swipes anyone it swings
 * through, and at enemies outside grab reach it lobs powder kegs ({@code barrel_throw}) or TNT ({@code tnt:}).
 */
public class Kraken extends ActiveAbility {
    private static final int SWIPE_SEGMENTS = 12;
    private static final Particle.DustOptions TIP_DUST = new Particle.DustOptions(Color.fromRGB(120, 230, 210), 1.2f);

    private enum State { RISING, IDLE, REACH, LIFT, SLAM, RECOVER, WINDUP, SINKING }

    /** His cannon stays quiet this long after a tentacle, so the click that raised the last one doesn't fire it too. */
    private static final int POST_RAISE_LOCKOUT_TICKS = 10;

    private final int tentacleCount, placeIntervalTicks;
    private final boolean primaryRaises;
    private final double length, range, bodyWidth, grabRadius;
    private final double grabDamage, slamDamage, slamKnockback, slamLift, slamSplash, swipeDamage, swipeKnockback;
    private final int reachTicks, liftTicks, recoverTicks, riseTicks, regrabTicks;
    private final long swipeGraceMs;
    private final @Nullable KrakenTnt tnt;
    private final boolean barrelThrow, barrelContact;
    private final double throwRange, barrelSpeed;
    private final int throwIntervalTicks, throwWindupTicks, barrelHp;
    private final StatusEffects.Spec grabStatus;
    private final SoundEffect emergeSound, grabSound, slamSound, sinkSound, barrelSound, hitSound;
    private final VisualEffect hitVisual;

    private final List<Tentacle> tentacles = new ArrayList<>();
    /** Until which {@link #age} a slammed enemy can't be grabbed again, by any tentacle. */
    private final Map<UUID, Integer> safeUntil = new HashMap<>();
    private World world;
    private int placed, sincePlace;
    private int age;
    private boolean ending;

    public Kraken(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        tentacleCount = Math.max(1, Configs.requireInt(this.config, "tentacles"));
        placeIntervalTicks = (int) Math.round(Configs.requireDouble(this.config, "place_interval") * Heroes.TICKS_PER_SECOND);
        length = Configs.requireDouble(this.config, "length");
        range = Configs.requireDouble(this.config, "range");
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
        reachTicks = (int) Math.round(Configs.requireDouble(this.config, "reach_time") * Heroes.TICKS_PER_SECOND);
        liftTicks = (int) Math.round(Configs.requireDouble(this.config, "lift_time") * Heroes.TICKS_PER_SECOND);
        recoverTicks = (int) Math.round(Configs.requireDouble(this.config, "recover_time") * Heroes.TICKS_PER_SECOND);
        regrabTicks = (int) Math.round(Configs.requireDouble(this.config, "regrab_delay") * Heroes.TICKS_PER_SECOND);
        riseTicks = Math.max(1, (int) Math.round(Configs.requireDouble(this.config, "rise_time") * Heroes.TICKS_PER_SECOND));
        primaryRaises = Configs.requireBoolean(this.config, "primary_raises");
        barrelThrow = this.config.getBoolean("barrel_throw", false);
        tnt = this.config.contains("tnt") ? new KrakenTnt(Configs.requireSection(this.config, "tnt"), skin, type) : null;
        if (tnt != null && barrelThrow) throw new IllegalStateException("Kraken can throw kegs (barrel_throw) or TNT (tnt:), not both");
        String thrown = tnt != null ? "tnt.throw" : "barrel";
        boolean throwing = tnt != null || barrelThrow;
        throwRange = throwing ? Configs.requireDouble(this.config, thrown + "_range") : 0;
        throwIntervalTicks = throwing ? (int) Math.round(Configs.requireDouble(this.config, thrown + "_interval") * Heroes.TICKS_PER_SECOND) : 0;
        throwWindupTicks = throwing ? Math.max(1, (int) Math.round(Configs.requireDouble(this.config, thrown + "_windup") * Heroes.TICKS_PER_SECOND)) : 1;
        barrelSpeed = barrelThrow ? Configs.requireDouble(this.config, "barrel_speed") : 1;
        barrelHp = barrelThrow ? Configs.requireInt(this.config, "barrel_hp") : 1;
        barrelContact = barrelThrow && Configs.requireBoolean(this.config, "barrel_explode_on_contact");
        grabStatus = StatusEffects.Spec.fromConfigIndefinite(this.config);
        emergeSound = SoundEffect.optional(this.config, "visuals.emerge_sound");
        grabSound = SoundEffect.optional(this.config, "visuals.grab_sound");
        slamSound = SoundEffect.optional(this.config, "visuals.slam_sound");
        sinkSound = SoundEffect.optional(this.config, "visuals.sink_sound");
        barrelSound = SoundEffect.optional(this.config, "visuals.barrel_sound");
        hitSound = SoundEffect.optional(this.config, "visuals.hit_sound");
        hitVisual = VisualEffect.optional(this.config, "visuals.hit_visual");
    }

    // ------------------------------------------------------------------ cast / end

    @Override
    protected void onActivate(Hero hero) {
        // Clear any still-sinking tentacles from a prior cast before raising new ones.
        removeAll();
        Controller c = hero.getController();
        LivingEntity self = c.getEntity();
        world = self.getWorld();
        age = 0;
        safeUntil.clear();
        placed = 0;
        sincePlace = 0;
        if (!primaryRaises) place(hero);
    }

    /** Ult key again while active: raise the next tentacle where Gravy is looking. */
    @Override
    protected boolean canRecast(Hero hero) {
        return !primaryRaises && isActive() && placed < tentacleCount;
    }

    @Override
    protected boolean tryRecast(Hero hero) {
        if (sincePlace < placeIntervalTicks) return false;
        return place(hero);
    }

    private boolean place(Hero hero) {
        if (placed >= tentacleCount) return false;
        Controller c = hero.getController();
        Location base = aimGround(hero, c);
        if (base == null) return false;
        emergeSound.play(base, c);
        tentacles.add(new Tentacle(base, placed * 1.7 + ThreadLocalRandom.current().nextDouble(0, 1)));
        if (primaryRaises && placed == 0) cooldown.start(activeDurationFor(hero));
        placed++;
        sincePlace = 0;
        int left = tentacleCount - placed;
        if (primaryRaises && left > 0) return true; // armPrimary keeps the count on his action bar
        String key = left > 1 ? "ability.gravyjones.tentacles-left"
                : left == 1 ? "ability.gravyjones.tentacle-left"
                : "ability.gravyjones.tentacles-all-up";
        c.sendActionBar(GameConfigManager.getMessage(key, Map.of("count", String.valueOf(left))));
        return true;
    }

    /** Hands his primary button to the next tentacle. A button still held down has to be let go of first. */
    private void armPrimary(Hero hero) {
        if (DeckCannon.isManning(hero)) return; // the cannon's own trigger
        Controller c = hero.getController();
        c.showActionBarPrompt(GameConfigManager.getMessage("ability.gravyjones.tentacles-armed",
                Map.of("count", String.valueOf(tentacleCount - placed))));
        if (sincePlace < placeIntervalTicks || c.isUseHeld()) {
            hero.suppressPrimary(2);
            return;
        }
        hero.setPrimaryOverride(() -> {
            if (DeckCannon.isManning(hero)) return;
            place(hero);
            hero.suppressPrimary(POST_RAISE_LOCKOUT_TICKS);
        });
    }

    /** Where Gravy is aiming (clamped to practice bounds), dropped to the ground beneath it. */
    private @Nullable Location aimGround(Hero hero, Controller c) {
        Location eye = c.getEyeLocation();
        Vector dir = eye.getDirection();
        if (dir.lengthSquared() < 1.0E-9) return null;
        dir.normalize();
        double reach = PracticeManager.clampPracticeRange(hero, eye, dir, range);
        if (reach <= 0) return null;

        RayTraceResult r = world.rayTraceBlocks(eye, dir, reach, FluidCollisionMode.NEVER, true,
                b -> b.getType() != Material.BARRIER && b.getType() != Material.LIGHT);
        Location at = r != null ? r.getHitPosition().toLocation(world) : eye.clone().add(dir.clone().multiply(reach));
        Location grounded = ground(at.clone().add(0, 0.5, 0));
        if (PracticeManager.isWithinPracticeBounds(hero, grounded)) return grounded;
        return PracticeManager.isWithinPracticeBounds(hero, at) ? at : null;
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
        LivingEntity self = c != null ? c.getEntity() : null;
        if (self == null) return;
        // Bots raise remaining tentacles automatically once per second.
        if (placed < tentacleCount && !Interactions.isRealPlayer(self) && sincePlace >= 20) {
            place(hero);
        }
        if (primaryRaises && placed < tentacleCount && Interactions.isRealPlayer(self)) armPrimary(hero);
        List<LivingEntity> enemies = enemies(hero, self);
        for (Tentacle t : new ArrayList<>(tentacles)) {
            if (!isActive()) break;
            t.tick(hero, self, enemies);
        }
    }

    @Override
    protected void onAlwaysTick(Hero hero) {
        if (tnt != null) tnt.tick(hero);
        if (!ending) return;
        boolean any = false;
        for (Tentacle t : new ArrayList<>(tentacles)) {
            any |= !t.tickSink();
        }
        if (!any) {
            tentacles.clear();
            ending = false;
        }
    }

    @Override
    protected void onDeactivate(Hero hero) {
        if (primaryRaises && !DeckCannon.isManning(hero)) hero.clearPrimaryOverride();
        StatusEffects.removeAllFrom(this);
        if (tentacles.isEmpty()) return;
        for (Tentacle t : new ArrayList<>(tentacles)) t.beginSink();
        ending = true;
        Controller c = hero.getController();
        if (c != null && !tentacles.isEmpty()) sinkSound.play(tentacles.get(0).base, c);
    }

    @Override
    protected void onActiveDeath(Hero hero) {
        if (tnt != null) tnt.onOwnerLost(hero);
        removeAll();
    }

    @Override
    protected void onActiveOwnerLost(Hero hero) {
        if (tnt != null) tnt.onOwnerLost(hero);
        removeAll();
    }

    private void removeAll() {
        StatusEffects.removeAllFrom(this);
        for (Tentacle t : new ArrayList<>(tentacles)) t.remove();
        tentacles.clear();
        ending = false;
    }

    // ------------------------------------------------------------------ targets

    private List<LivingEntity> enemies(Hero hero, LivingEntity self) {
        List<LivingEntity> raw;
        if (GameManager.getEntityGame(self) != null) {
            raw = Targeting.enemies(self, true);
        } else if (self instanceof Player player && PracticeManager.isPracticing(player)) {
            raw = PracticeManager.enemiesFor(self);
        } else {
            return List.of();
        }
        List<LivingEntity> out = new ArrayList<>(raw.size());
        for (LivingEntity e : raw) {
            if (e.getWorld().equals(world) && PracticeManager.isWithinPracticeBounds(hero, e.getLocation())) {
                out.add(e);
            }
        }
        return out;
    }

    private boolean isSafe(LivingEntity enemy) {
        return safeUntil.getOrDefault(enemy.getUniqueId(), 0) > age;
    }

    /** What tells Jones, from across the map, that a tentacle got someone. */
    private void feedback(Hero hero, LivingEntity victim) {
        hitSound.play(victim.getEyeLocation(), hero.getController());
        hitVisual.play(victim.getEyeLocation());
    }

    // ------------------------------------------------------------------ one tentacle

    private final class Tentacle {
        final Location base;
        final Vector baseV;
        final double phase;
        final TentacleSkin skin;
        final Map<UUID, Long> swiped = new HashMap<>();
        State state = State.RISING;
        int stateAge;
        Vector tip;
        Vector tipGoal;
        LivingEntity target;
        Vector slamPoint;
        double grown;
        int throwWait;
        ItemDisplay heldCharge; // the keg or TNT it is about to throw

        Tentacle(Location base, double phase) {
            this.base = base;
            this.baseV = base.toVector();
            this.phase = phase;
            this.skin = new TentacleSkin(base, 12);
            this.tip = baseV.clone();
            this.tipGoal = idleTip();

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
            if (throwWait > 0) throwWait--;
            switch (state) {
                case RISING -> {
                    grown = Math.min(1.0, stateAge / (double) riseTicks);
                    tipGoal = idleTip();
                    if (grown >= 1.0) set(State.IDLE);
                }
                case IDLE -> {
                    grown = 1.0;
                    tipGoal = idleTip();
                    LivingEntity prey = nearest(hero, self, enemies);
                    if (prey != null) {
                        target = prey;
                        set(State.REACH);
                    } else if ((tnt != null || barrelThrow) && throwWait <= 0) {
                        LivingEntity far = throwTarget(hero, self, enemies);
                        if (far != null) startWindup(hero, far);
                    }
                }
                case WINDUP -> {
                    if (!valid(hero, self, target)) {
                        dropHeldCharge();
                        target = null;
                        set(State.RECOVER);
                        break;
                    }
                    tipGoal = baseV.clone().add(up().multiply(length * 0.9)).subtract(horizontalAway(target).multiply(length * 0.35));
                    if (heldCharge != null && heldCharge.isValid()) {
                        heldCharge.teleport(AbstractDisplayBuilder.canonical(tip.toLocation(world).add(0, -0.4, 0)));
                    }
                    if (stateAge >= throwWindupTicks) throwCharge(hero, self);
                }
                case REACH -> {
                    if (!valid(hero, self, target) || StatusEffects.hasFrom(target, Kraken.this) || isSafe(target) || stateAge > reachTicks
                            || target.getLocation().toVector().distance(baseV) > length + 1.5) {
                        target = null;
                        set(State.RECOVER);
                        break;
                    }
                    tipGoal = center(target);
                    if (tip.distance(center(target)) <= grabRadius) grab(hero);
                }
                case LIFT -> {
                    if (!valid(hero, self, target)) {
                        release();
                        set(State.RECOVER);
                        break;
                    }
                    Vector away = horizontalAway(target);
                    tipGoal = baseV.clone().add(up().multiply(length * 0.95)).add(away.clone().multiply(1.2));
                    carry();
                    if (stateAge >= liftTicks) {
                        Location candidate = ground(baseV.clone().add(away.multiply(length * 0.6)).toLocation(world));
                        slamPoint = PracticeManager.isWithinPracticeBounds(hero, candidate) ? candidate.toVector() : baseV.clone();
                        set(State.SLAM);
                    }
                }
                case SLAM -> {
                    if (!valid(hero, self, target)) {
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
            dropHeldCharge();
            set(State.SINKING);
        }

        private @Nullable LivingEntity throwTarget(Hero hero, LivingEntity self, List<LivingEntity> enemies) {
            LivingEntity best = null;
            double bestD = throwRange * throwRange;
            double reach2 = (length + 0.5) * (length + 0.5);
            for (LivingEntity e : enemies) {
                if (!valid(hero, self, e) || StatusEffects.hasFrom(e, Kraken.this)) continue;
                double d = e.getLocation().toVector().distanceSquared(baseV);
                if (d <= reach2 || d >= bestD) continue;
                bestD = d;
                best = e;
            }
            return best;
        }

        private void startWindup(Hero hero, LivingEntity at) {
            PowderKegs kegs = hero.findAbility(PowderKegs.class).orElse(null);
            if (tnt == null && kegs == null) {
                throwWait = throwIntervalTicks;
                return;
            }
            target = at;
            set(State.WINDUP);
            heldCharge = tnt != null
                    ? tnt.spawnDisplay(tip.toLocation(world))
                    : ItemDisplayBuilder.create(tip.toLocation(world))
                            .modelData(kegs.kegModel(), hero.getSkin().getId())
                            .scale(0.8f)
                            .teleportDuration(1)
                            .spawn();
            world.spawnParticle(Particle.SPLASH, tip.toLocation(world), 20, 0.4, 0.4, 0.4, 0);
        }

        private void throwCharge(Hero hero, LivingEntity self) {
            PowderKegs kegs = hero.findAbility(PowderKegs.class).orElse(null);
            Location from = tip.toLocation(world);
            dropHeldCharge();
            if (tnt != null && valid(hero, self, target)) {
                tnt.lob(hero, from, center(target).toLocation(world));
                followThrough();
            } else if (kegs != null && valid(hero, self, target)) {
                Vector d = target.getLocation().toVector().subtract(from.toVector());
                double horizontal = Math.sqrt(d.getX() * d.getX() + d.getZ() * d.getZ());
                double ticks = Math.max(8, horizontal / Math.max(0.1, barrelSpeed));
                double g = kegs.throwGravity();
                // Kegs apply gravity g before moving each tick: y(T) = vy*T - g*T(T+1)/2.
                Vector v = new Vector(d.getX() / ticks, d.getY() / ticks + g * (ticks + 1) / 2, d.getZ() / ticks);
                kegs.lob(hero, from, v, barrelHp, barrelContact);
                barrelSound.play(from, hero.getController());
                followThrough();
            }
            throwWait = throwIntervalTicks;
            target = null;
            set(State.RECOVER);
        }

        /** Whips the tip out after what it threw. */
        private void followThrough() {
            tipGoal = baseV.clone().add(up().multiply(length * 0.7)).add(horizontalAway(target).multiply(length * 0.5));
        }

        private void dropHeldCharge() {
            if (heldCharge != null && heldCharge.isValid()) heldCharge.remove();
            heldCharge = null;
        }

        private @Nullable LivingEntity nearest(Hero hero, LivingEntity self, List<LivingEntity> enemies) {
            LivingEntity best = null;
            double bestD = (length + 0.5) * (length + 0.5);
            for (LivingEntity e : enemies) {
                if (!valid(hero, self, e) || StatusEffects.hasFrom(e, Kraken.this) || isSafe(e)) continue;
                double d = e.getLocation().toVector().distanceSquared(baseV);
                if (d < bestD) {
                    bestD = d;
                    best = e;
                }
            }
            return best;
        }

        private boolean valid(Hero hero, LivingEntity self, @Nullable LivingEntity e) {
            return e != null && e.isValid() && e.getWorld().equals(world)
                    && Hitbox.isAlive(e) && GameManager.canTarget(self, e)
                    && PracticeManager.isWithinPracticeBounds(hero, e.getLocation());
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
            boolean accepted = hit(hero, target).damage(grabDamage).execute();
            if (!accepted) {
                target = null;
                set(State.RECOVER);
                return;
            }
            feedback(hero, target);
            StatusEffects.applyTo(target, grabStatus, Kraken.this, hero, null);
            grabSound.play(target.getLocation(), hero.getController());
            world.spawnParticle(Particle.SPLASH, target.getLocation().add(0, 1, 0), 25, 0.4, 0.5, 0.4, 0);
            set(State.LIFT);
        }

        /** Pulls the grabbed enemy along with the tentacle tip. */
        private void carry() {
            Vector to = tip.clone().subtract(center(target));
            Interactions.applyVelocity(target, to.multiply(0.6));
            target.setFallDistance(0);
        }

        private void slam(Hero hero, LivingEntity self, List<LivingEntity> enemies) {
            LivingEntity slammed = target;
            release();
            Location at = slamPoint.toLocation(world);
            slamSound.play(at, hero.getController());
            Block under = at.clone().add(0, -0.3, 0).getBlock();
            Material groundMat = under.getType().isAir() ? Material.STONE : under.getType();
            world.spawnParticle(Particle.EXPLOSION, at, 1, 0, 0, 0, 0);
            world.spawnParticle(Particle.BLOCK, at.clone().add(0, 0.3, 0), 50, 1.0, 0.2, 1.0, 0.3, groundMat.createBlockData());
            world.spawnParticle(Particle.SPLASH, at.clone().add(0, 0.5, 0), 60, 1.2, 0.4, 1.2, 0);
            if (slammed != null && valid(hero, self, slammed)) {
                hit(hero, slammed).damage(slamDamage).knockback(slamKnockback).verticalKnockback(slamLift)
                        .fromLocation(baseV.toLocation(world)).execute();
                feedback(hero, slammed);
                safeUntil.put(slammed.getUniqueId(), age + regrabTicks);
            }
            for (LivingEntity e : enemies) {
                if (e == slammed || !valid(hero, self, e) || e.getLocation().distanceSquared(at) > slamSplash * slamSplash) continue;
                hit(hero, e).damage(slamDamage * 0.4).knockback(slamKnockback * 0.5).fromLocation(at).execute();
                feedback(hero, e);
            }
            set(State.RECOVER);
        }

        private void release() {
            if (target != null) {
                StatusEffects.removeFrom(target, Kraken.this);
                target = null;
            }
        }

        /** Lays the textured tentacle along its curve and returns sample points for body swipes. */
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

            Vector[] pts = new Vector[SWIPE_SEGMENTS];
            for (int i = 0; i < SWIPE_SEGMENTS; i++) {
                double t = (i + 1) / (double) SWIPE_SEGMENTS;
                double u = 1 - t;
                Vector p = p0.clone().multiply(u * u).add(p1.clone().multiply(2 * u * t)).add(p2.clone().multiply(t * t));
                double wiggle = Math.sin(age * 0.22 + phase + t * 5.5) * 0.45 * t;
                pts[i] = p.add(bend.clone().multiply(wiggle));
            }
            return pts;
        }

        /** Anyone the tentacle's body swings through is shoved away. */
        private void swipe(Hero hero, LivingEntity self, List<LivingEntity> enemies, Vector[] pts) {
            if (swipeDamage <= 0 && swipeKnockback <= 0) return;
            long now = System.currentTimeMillis();
            Vector prev = baseV;
            for (LivingEntity e : enemies) {
                if (!valid(hero, self, e) || StatusEffects.hasFrom(e, Kraken.this)) continue;
                Long last = swiped.get(e.getUniqueId());
                if (last != null && now - last < swipeGraceMs) continue;
                Vector c = center(e);
                Vector a = prev;
                for (Vector b : pts) {
                    if (distanceToSegment(c, a, b) <= bodyWidth) {
                        swiped.put(e.getUniqueId(), now);
                        hit(hero, e).damage(swipeDamage).knockback(swipeKnockback).fromLocation(b.toLocation(world)).execute();
                        feedback(hero, e);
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
                world.spawnParticle(Particle.DUST, pts[pts.length - 1].toLocation(world), 2, 0.15, 0.15, 0.15, 0, TIP_DUST);
            }
        }

        void remove() {
            release();
            skin.remove();
            dropHeldCharge();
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
