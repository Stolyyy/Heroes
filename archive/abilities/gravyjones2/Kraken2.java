package me.stolyy.heroes.ability.kit.gravyjones2;

import me.stolyy.heroes.ability.kit.gravyjones.KegHost;
import me.stolyy.heroes.vfx.cosmetic.CosmeticManager;
import org.bukkit.inventory.ItemStack;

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

/**
 * Let Loose the Kraken (SMASH). Up to {@code tentacles} giant tentacles raised one at a time where
 * Gravy is looking (first on activation, subsequent ones on recast spaced by {@code place_interval}).
 * Each tentacle hunts the nearest enemy in reach, grabs and restricts them via its YAML
 * {@code status:} block, lifts them high, and slams them down. Its body swipes anyone it swings
 * through, and with {@code barrel_throw} enabled it lobs powder kegs at enemies outside grab reach.
 */
public class Kraken2 extends ActiveAbility {
    private static final int SWIPE_SEGMENTS = 12;
    private static final Particle.DustOptions TIP_DUST = new Particle.DustOptions(Color.fromRGB(120, 230, 210), 1.2f);

    private enum State { RISING, IDLE, REACH, LIFT, SLAM, RECOVER, WINDUP, SINKING }

    private final int tentacleCount, placeIntervalTicks;
    private final double length, range, bodyWidth, grabRadius;
    private final double grabDamage, slamDamage, slamKnockback, slamLift, slamSplash, swipeDamage, swipeKnockback;
    private final int reachTicks, liftTicks, recoverTicks, riseTicks;
    private final long swipeGraceMs;
    private final boolean barrelThrow, barrelContact;
    private final double barrelRange, barrelSpeed;
    private final int barrelIntervalTicks, barrelWindupTicks, barrelHp;
    private final StatusEffects.Spec grabStatus;
    private final SoundEffect emergeSound, grabSound, slamSound, sinkSound, barrelSound;
    private final String armedItemTexture;
    private final int postPlacePrimaryLockoutTicks;

    private final List<Tentacle> tentacles = new ArrayList<>();
    private World world;
    private int placed, sincePlace;
    private int age;
    private boolean ending;
    private boolean placingArmed;
    private @Nullable ItemStack savedPrimaryItem;

    public Kraken2(ConfigurationSection config, HeroSkin skin) {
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
        riseTicks = Math.max(1, (int) Math.round(Configs.requireDouble(this.config, "rise_time") * Heroes.TICKS_PER_SECOND));
        barrelThrow = this.config.getBoolean("barrel_throw", false);
        barrelRange = barrelThrow ? Configs.requireDouble(this.config, "barrel_range") : 0;
        barrelSpeed = barrelThrow ? Configs.requireDouble(this.config, "barrel_speed") : 1;
        barrelIntervalTicks = barrelThrow ? (int) Math.round(Configs.requireDouble(this.config, "barrel_interval") * Heroes.TICKS_PER_SECOND) : 0;
        barrelWindupTicks = barrelThrow ? Math.max(1, (int) Math.round(Configs.requireDouble(this.config, "barrel_windup") * Heroes.TICKS_PER_SECOND)) : 1;
        barrelHp = barrelThrow ? Configs.requireInt(this.config, "barrel_hp") : 1;
        barrelContact = barrelThrow && Configs.requireBoolean(this.config, "barrel_explode_on_contact");
        grabStatus = StatusEffects.Spec.fromConfigIndefinite(this.config);
        emergeSound = SoundEffect.optional(this.config, "visuals.emerge_sound");
        grabSound = SoundEffect.optional(this.config, "visuals.grab_sound");
        slamSound = SoundEffect.optional(this.config, "visuals.slam_sound");
        sinkSound = SoundEffect.optional(this.config, "visuals.sink_sound");
        barrelSound = SoundEffect.optional(this.config, "visuals.barrel_sound");
        armedItemTexture = Configs.requireString(this.config, "visuals.armed_item_texture");
        postPlacePrimaryLockoutTicks = Configs.requireInt(this.config, "post_place_primary_lockout_ticks");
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
        placed = 0;
        sincePlace = placeIntervalTicks; // ready for the first right-click immediately
        armWeapon(hero);
        sendPlaceActionBar(hero);
    }

    private void armWeapon(Hero hero) {
        placingArmed = true;
        Controller c = hero.getController();
        if (c != null) {
            ItemStack current = c.getInventoryItem(CosmeticManager.SLOT_PRIMARY);
            savedPrimaryItem = current != null ? current.clone() : null;
            CosmeticManager.setHeldModel(hero, armedItemTexture);
        }
        hero.setPrimaryOverride(() -> onPrimaryPlace(hero));
    }

    private void disarmWeapon(Hero hero) {
        if (!placingArmed) return;
        placingArmed = false;
        hero.clearPrimaryOverride();
        Controller c = hero.getController();
        if (c != null && savedPrimaryItem != null) {
            c.setInventoryItem(CosmeticManager.SLOT_PRIMARY, savedPrimaryItem);
        } else if (c != null) {
            CosmeticManager.setHeldModel(hero, CosmeticManager.defaultHeldTexture(hero));
        }
        savedPrimaryItem = null;
    }

    private void onPrimaryPlace(Hero hero) {
        if (!placingArmed || !isActive()) return;
        if (sincePlace < placeIntervalTicks) {
            hero.setPrimaryOverride(() -> onPrimaryPlace(hero));
            return;
        }
        boolean placedOk = place(hero);
        if (placed >= tentacleCount) {
            disarmWeapon(hero);
            if (postPlacePrimaryLockoutTicks > 0) {
                hero.suppressPrimary(postPlacePrimaryLockoutTicks);
            }
        } else {
            hero.setPrimaryOverride(() -> onPrimaryPlace(hero));
            if (!placedOk) sendPlaceActionBar(hero);
        }
    }

    private void sendPlaceActionBar(Hero hero) {
        Controller c = hero.getController();
        if (c == null) return;
        int left = Math.max(0, tentacleCount - placed);
        double seconds = Math.max(0.0, cooldown.getActiveTimeRemaining() / 1000.0);
        String key = left > 1 ? "ability.gravyjones2.tentacles-left"
                : left == 1 ? "ability.gravyjones2.tentacle-left"
                : "ability.gravyjones.tentacles-all-up";
        c.sendActionBar(GameConfigManager.getMessage(key,
                Map.of("count", String.valueOf(left), "seconds", String.format("%.1f", seconds))));
    }

    @Override
    protected boolean canRecast(Hero hero) {
        return false;
    }

    @Override
    protected boolean tryRecast(Hero hero) {
        return false;
    }

    private boolean place(Hero hero) {
        if (placed >= tentacleCount) return false;
        Controller c = hero.getController();
        Location base = aimGround(hero, c);
        if (base == null) return false;
        emergeSound.play(base, c);
        tentacles.add(new Tentacle(base, placed * 1.7 + ThreadLocalRandom.current().nextDouble(0, 1)));
        placed++;
        sincePlace = 0;
        sendPlaceActionBar(hero);
        return true;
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
        if (placingArmed) {
            sendPlaceActionBar(hero);
        }
        // Bots raise remaining tentacles automatically once per second.
        if (placed < tentacleCount && !Interactions.isRealPlayer(self) && sincePlace >= 20) {
            place(hero);
            if (placed >= tentacleCount) disarmWeapon(hero);
        }
        List<LivingEntity> enemies = enemies(hero, self);
        for (Tentacle t : new ArrayList<>(tentacles)) {
            if (!isActive()) break;
            t.tick(hero, self, enemies);
        }
    }

    @Override
    protected void onAlwaysTick(Hero hero) {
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
        disarmWeapon(hero);
        StatusEffects.removeAllFrom(this);
        if (tentacles.isEmpty()) return;
        for (Tentacle t : new ArrayList<>(tentacles)) t.beginSink();
        ending = true;
        Controller c = hero.getController();
        if (c != null && !tentacles.isEmpty()) sinkSound.play(tentacles.get(0).base, c);
    }

    @Override
    protected void onActiveDeath(Hero hero) {
        disarmWeapon(hero);
        removeAll();
    }

    @Override
    protected void onActiveOwnerLost(Hero hero) {
        disarmWeapon(hero);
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
        int barrelWait;
        ItemDisplay heldKeg;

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
                    LivingEntity prey = nearest(hero, self, enemies);
                    if (prey != null) {
                        target = prey;
                        set(State.REACH);
                    } else if (barrelThrow && barrelWait <= 0) {
                        LivingEntity far = barrelTarget(hero, self, enemies);
                        if (far != null) startWindup(hero, far);
                    }
                }
                case WINDUP -> {
                    if (!valid(hero, self, target)) {
                        dropHeldKeg();
                        target = null;
                        set(State.RECOVER);
                        break;
                    }
                    tipGoal = baseV.clone().add(up().multiply(length * 0.9)).subtract(horizontalAway(target).multiply(length * 0.35));
                    if (heldKeg != null && heldKeg.isValid()) {
                        heldKeg.teleport(AbstractDisplayBuilder.canonical(tip.toLocation(world).add(0, -0.4, 0)));
                    }
                    if (stateAge >= barrelWindupTicks) throwBarrel(hero, self);
                }
                case REACH -> {
                    if (!valid(hero, self, target) || StatusEffects.hasFrom(target, Kraken2.this) || stateAge > reachTicks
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
            dropHeldKeg();
            set(State.SINKING);
        }

        private @Nullable LivingEntity barrelTarget(Hero hero, LivingEntity self, List<LivingEntity> enemies) {
            LivingEntity best = null;
            double bestD = barrelRange * barrelRange;
            double reach2 = (length + 0.5) * (length + 0.5);
            for (LivingEntity e : enemies) {
                if (!valid(hero, self, e) || StatusEffects.hasFrom(e, Kraken2.this)) continue;
                double d = e.getLocation().toVector().distanceSquared(baseV);
                if (d <= reach2 || d >= bestD) continue;
                bestD = d;
                best = e;
            }
            return best;
        }

        private void startWindup(Hero hero, LivingEntity at) {
            KegHost kegs = hero.findAbility(KegHost.class).orElse(null);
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

        private void throwBarrel(Hero hero, LivingEntity self) {
            KegHost kegs = hero.findAbility(KegHost.class).orElse(null);
            Location from = tip.toLocation(world);
            dropHeldKeg();
            if (kegs != null && valid(hero, self, target)) {
                Vector d = target.getLocation().toVector().subtract(from.toVector());
                double horizontal = Math.sqrt(d.getX() * d.getX() + d.getZ() * d.getZ());
                double ticks = Math.max(8, horizontal / Math.max(0.1, barrelSpeed));
                double g = kegs.throwGravity();
                // Kegs apply gravity g before moving each tick: y(T) = vy*T - g*T(T+1)/2.
                Vector v = new Vector(d.getX() / ticks, d.getY() / ticks + g * (ticks + 1) / 2, d.getZ() / ticks);
                kegs.lob(hero, from, v, barrelHp, barrelContact);
                barrelSound.play(from, hero.getController());
                tipGoal = baseV.clone().add(up().multiply(length * 0.7)).add(horizontalAway(target).multiply(length * 0.5));
            }
            barrelWait = barrelIntervalTicks;
            target = null;
            set(State.RECOVER);
        }

        private void dropHeldKeg() {
            if (heldKeg != null && heldKeg.isValid()) heldKeg.remove();
            heldKeg = null;
        }

        private @Nullable LivingEntity nearest(Hero hero, LivingEntity self, List<LivingEntity> enemies) {
            LivingEntity best = null;
            double bestD = (length + 0.5) * (length + 0.5);
            for (LivingEntity e : enemies) {
                if (!valid(hero, self, e) || StatusEffects.hasFrom(e, Kraken2.this)) continue;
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
            StatusEffects.applyTo(target, grabStatus, Kraken2.this, hero, null);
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
            }
            for (LivingEntity e : enemies) {
                if (e == slammed || !valid(hero, self, e) || e.getLocation().distanceSquared(at) > slamSplash * slamSplash) continue;
                hit(hero, e).damage(slamDamage * 0.4).knockback(slamKnockback * 0.5).fromLocation(at).execute();
            }
            set(State.RECOVER);
        }

        private void release() {
            if (target != null) {
                StatusEffects.removeFrom(target, Kraken2.this);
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
                if (!valid(hero, self, e) || StatusEffects.hasFrom(e, Kraken2.this)) continue;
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
                world.spawnParticle(Particle.DUST, pts[pts.length - 1].toLocation(world), 2, 0.15, 0.15, 0.15, 0, TIP_DUST);
            }
        }

        void remove() {
            release();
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
