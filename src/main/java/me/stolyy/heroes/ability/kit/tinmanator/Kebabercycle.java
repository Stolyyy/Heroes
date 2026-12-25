package me.stolyy.heroes.ability.kit.tinmanator;

import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.ability.kit.redpool.Crater;
import me.stolyy.heroes.ability.template.ActiveAbility;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.mechanics.StatusEffects;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.physics.Interactions;
import me.stolyy.heroes.physics.WallDetection;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.util.GameConfigManager;
import me.stolyy.heroes.vfx.cosmetic.CosmeticManager;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.AbstractDisplayBuilder;
import me.stolyy.heroes.vfx.effect.DisplayTags;
import me.stolyy.heroes.vfx.effect.ItemDisplayBuilder;
import me.stolyy.heroes.vfx.effect.ParticleBuilder;
import me.stolyy.heroes.vfx.effect.RideDisplay;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import me.stolyy.heroes.vfx.effect.TextDisplayBuilder;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Input;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Kebabercycle (SMASH). Mounts Tinmanator on a supercharged motorcycle for {@code skewer_window}
 * seconds, skewering enemies onto the front of the bike. Once at least one enemy is skewered, a
 * separate {@code skewered_duration} timer begins; crashing into a wall or running out of time
 * triggers a massive explosion that scorches full solid blocks (without removing them) and blasts
 * Tinmanator into a bouncing head (with a visible nametag) for {@code head_duration} seconds
 * before reforming.
 */
public class Kebabercycle extends ActiveAbility {
    private static final Object RIDE_KEY = new Object();
    private static final Object HEAD_KEY = new Object();
    private static final double RIDER_WIDTH = 0.6;
    private static final double RIDER_HEIGHT = 1.8;

    private static final ParticleBuilder TRAIL_FLAME = ParticleBuilder.of(Particle.FLAME)
            .count(2).offset(0.1, 0.1, 0.1).extra(0.02);
    private static final ParticleBuilder TRAIL_SMOKE = ParticleBuilder.of(Particle.LARGE_SMOKE)
            .count(1).offset(0.1, 0.1, 0.1).extra(0.01);
    private static final ParticleBuilder SKEWER_SPARK = ParticleBuilder.of(Particle.CRIT)
            .count(14).offset(0.25, 0.3, 0.25).extra(0.25);

    private enum Phase { NONE, SEEK, SKEWERED, HEAD }

    private final double rideSpeed;
    private final double steerBlend;
    private final double gravity;
    private final double hopPower;
    private final double rideKnockbackTaken;
    private final double rideDamageTaken;
    private final int skewerWindowTicks;
    private final int skeweredDurationTicks;
    private final boolean crashBeforeSkewer;
    private final double skewerRadius;
    private final double skewerDamage;
    private final double skewerSpacing;
    private final int maxSkewered;

    private final double blastRadius;
    private final double verticalKnockback;
    private final Crater crater;

    private final int headDurationTicks;
    private final double headLaunch;
    private final double headScale;
    private final float headDisplayScale;
    private final double headKnockbackTaken;
    private final double headSpeed;
    private final double bounceVelocity;
    private final double hopSpeed;
    private final double regrowRadius;
    private final double regrowDamage;
    private final double regrowKnockback;

    private final StatusEffects.Spec lockStatus;
    private final SoundEffect engineSound;
    private final SoundEffect skewerSound;
    private final SoundEffect blastSound;
    private final SoundEffect bounceSound;
    private final SoundEffect regrowSound;

    private Phase phase = Phase.NONE;
    private int phaseTicks;
    private int age;

    // Riding state
    private @Nullable RideDisplay ride;
    private @Nullable UUID trackedBikeId;
    private @Nullable ItemDisplay bikeDisplay;
    private Vector heading = new Vector(0, 0, 1);
    private double vy;
    private final List<LivingEntity> skewered = new ArrayList<>();

    // Head state
    private @Nullable ItemDisplay headDisplay;
    private @Nullable TextDisplay nametagDisplay;
    private int bounceWait;
    private boolean regrowNaturally;
    private ItemStack @Nullable [] savedArmor;
    private @Nullable ItemStack savedHand;

    public Kebabercycle(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.rideSpeed = Configs.requireDouble(this.config, "ride_speed");
        this.steerBlend = Configs.requireDouble(this.config, "steer_blend");
        this.gravity = Configs.requireDouble(this.config, "gravity");
        this.hopPower = Configs.requireDouble(this.config, "hop_power");
        this.rideKnockbackTaken = Configs.requireDouble(this.config, "ride_knockback_taken");
        this.rideDamageTaken = Configs.requireDouble(this.config, "ride_damage_taken");
        double skewerWindowSec = Configs.requireDouble(this.config, "skewer_window");
        double skeweredDurationSec = Configs.requireDouble(this.config, "skewered_duration");
        double headDurationSec = Configs.requireDouble(this.config, "head_duration");
        this.skewerWindowTicks = Math.max(1, (int) Math.round(skewerWindowSec * 20));
        this.skeweredDurationTicks = Math.max(1, (int) Math.round(skeweredDurationSec * 20));
        this.headDurationTicks = Math.max(1, (int) Math.round(headDurationSec * 20));
        this.crashBeforeSkewer = Configs.requireBoolean(this.config, "crash_before_skewer");
        this.skewerRadius = Configs.requireDouble(this.config, "skewer_radius");
        this.skewerDamage = Configs.requireDouble(this.config, "skewer_damage");
        this.skewerSpacing = Configs.requireDouble(this.config, "skewer_spacing");
        this.maxSkewered = Configs.requireInt(this.config, "max_skewered");

        this.blastRadius = Configs.requireDouble(this.config, "blast_radius");
        this.verticalKnockback = Configs.requireDouble(this.config, "vertical_knockback");
        this.crater = new Crater(Configs.requireSection(this.config, "crater"));

        this.headLaunch = Configs.requireDouble(this.config, "head_launch");
        this.headScale = Configs.requireDouble(this.config, "head_scale");
        this.headDisplayScale = (float) Configs.requireDouble(this.config, "head_display_scale");
        this.headKnockbackTaken = Configs.requireDouble(this.config, "head_knockback_taken");
        this.headSpeed = Configs.requireDouble(this.config, "head_speed_multiplier");
        this.bounceVelocity = Configs.requireDouble(this.config, "bounce_velocity");
        this.hopSpeed = Configs.requireDouble(this.config, "hop_speed");
        this.regrowRadius = Configs.requireDouble(this.config, "regrow_radius");
        this.regrowDamage = Configs.requireDouble(this.config, "regrow_damage");
        this.regrowKnockback = Configs.requireDouble(this.config, "regrow_knockback");

        this.lockStatus = StatusEffects.Spec.fromConfigIndefinite(this.config);
        this.engineSound = SoundEffect.optional(this.config, "visuals.engine_sound");
        this.skewerSound = SoundEffect.optional(this.config, "visuals.skewer_sound");
        this.blastSound = SoundEffect.optional(this.config, "visuals.blast_sound");
        this.bounceSound = SoundEffect.optional(this.config, "visuals.bounce_sound");
        this.regrowSound = SoundEffect.optional(this.config, "visuals.regrow_sound");

        // Ensure ActiveAbility's timer covers the longest possible SEEK + SKEWERED + HEAD chain.
        this.activeDuration = (long) Math.ceil((skewerWindowSec + skeweredDurationSec + headDurationSec + 1.0) * 1000.0);
    }

    static boolean isBusy(Hero hero) {
        return hero.findAbility(Kebabercycle.class)
                .map(k -> k.isActive() || k.isWindingUp() || k.phase != Phase.NONE)
                .orElse(false);
    }

    static boolean isHeadless(Hero hero) {
        return hero.findAbility(Kebabercycle.class)
                .map(k -> k.phase == Phase.HEAD)
                .orElse(false);
    }

    @Override
    protected void onActivate(Hero hero) {
        Controller c = hero.getController();
        LivingEntity self = c.getEntity();
        Motorcycle moto = hero.requireAbility(Motorcycle.class);
        if (moto.isRiding()) {
            moto.dismount(hero, false);
        }

        Location at = self.getLocation();
        double seatHeight = moto.seatHeight();
        Location seatLoc = at.clone().add(0, seatHeight, 0);
        if (!WallDetection.isStandingClear(at.getWorld(), seatLoc, RIDER_WIDTH, RIDER_HEIGHT)) {
            seatLoc = at.clone();
        }

        Vector look = at.getDirection().setY(0);
        heading = look.lengthSquared() > 1.0E-6 ? look.normalize() : new Vector(0, 0, 1);
        vy = 0;
        age = 0;
        phaseTicks = 0;
        phase = Phase.SEEK;
        regrowNaturally = false;
        skewered.clear();

        ItemDisplay display = ItemDisplayBuilder.create(seatLoc)
                .tag(DisplayTags.VFX_DISPLAY)
                .modelData(moto.bikeModel(), hero.getSkin().getId())
                .scale(moto.bikeScale())
                .spawn();
        trackedBikeId = display.getUniqueId();
        TinmanatorListener.trackBike(trackedBikeId);
        ride = RideDisplay.mount(hero, display, moto.interpolationTicks());
        bikeDisplay = display;
        aimBike(moto);

        hero.getAttributes().addKnockbackTakenMultiplier(RIDE_KEY, rideKnockbackTaken);
        hero.getAttributes().addDamageTakenMultiplier(RIDE_KEY, rideDamageTaken);
        StatusEffects.applyTo(self, lockStatus, this, hero, null);
    }

    @Override
    protected void onActiveTick(Hero hero) {
        if (phase == Phase.SEEK || phase == Phase.SKEWERED) {
            tickRide(hero);
        } else if (phase == Phase.HEAD) {
            tickHead(hero);
        }
    }

    // ------------------------------------------------------------------ Ride & Skewer phases

    private void tickRide(Hero hero) {
        Controller c = hero.getController();
        LivingEntity self = c.getEntity();
        Motorcycle moto = hero.requireAbility(Motorcycle.class);

        if (ride == null || !ride.isValid() || bikeDisplay == null || !bikeDisplay.isValid()
                || !bikeDisplay.getPassengers().contains(self)) {
            detonate(hero, self.getLocation().add(0, 0.8, 0));
            return;
        }

        age++;
        phaseTicks++;
        World world = self.getWorld();
        double seatHeight = moto.seatHeight();
        Location at = ride.location().subtract(0, seatHeight, 0);
        double boxHeight = RIDER_HEIGHT + seatHeight;

        Vector look = self.getLocation().getDirection().setY(0);
        if (look.lengthSquared() > 1.0E-6) {
            heading = heading.clone().multiply(1.0 - steerBlend).add(look.normalize().multiply(steerBlend)).normalize();
        }

        BikePhysics.Step probe = BikePhysics.step(world, at.toVector(), heading, 0, vy, 0, 0.3, boxHeight);
        if (self instanceof Player p && Interactions.isRealPlayer(p)) {
            Input input = p.getCurrentInput();
            if (input.isJump() && probe.grounded() && vy <= 0) {
                vy = hopPower;
            }
        }

        BikePhysics.Step step = BikePhysics.step(world, at.toVector(), heading, rideSpeed, vy, gravity, 0.3, boxHeight);
        vy = step.vy();
        Location next = step.pos().toLocation(world);
        ride.moveTo(next.clone().add(0, seatHeight, 0));
        aimBike(moto);
        c.setFallDistance(0);

        if (age % 2 == 0) {
            TRAIL_FLAME.spawn(next.clone().subtract(heading.clone().multiply(1.1)).add(0, 0.4, 0));
            TRAIL_SMOKE.spawn(next.clone().subtract(heading.clone().multiply(1.2)).add(0, 0.45, 0));
        }
        if (age % 6 == 0) {
            engineSound.play(next);
        }

        // Prune invalid skewered victims
        skewered.removeIf(v -> !v.isValid() || v.isDead() || !v.getWorld().equals(world) || !Hitbox.isAlive(v));

        // Probe front of bike to skewer enemies
        Location skewerCenter = next.clone().add(0, 0.9, 0)
                .add(heading.clone().multiply(1.0 + skewerSpacing * skewered.size()));
        if (skewered.size() < maxSkewered && PracticeManager.isWithinPracticeBounds(hero, skewerCenter)) {
            for (LivingEntity victim : Hitbox.sphere(skewerCenter, skewerRadius)
                    .exclude(self)
                    .excludeTeammates(self)
                    .filter(v -> PracticeManager.isWithinPracticeBounds(hero, v.getLocation()))
                    .checkWalls(true)
                    .attackDamage(skewerDamage)
                    .get()) {
                if (skewered.size() >= maxSkewered) break;
                if (skewered.contains(victim)) continue;
                if (!hit(hero, victim).damage(skewerDamage).knockback(0).execute()) continue;
                skewered.add(victim);
                SKEWER_SPARK.spawn(victim.getLocation().add(0, 1.0, 0));
                skewerSound.play(victim.getLocation(), c);
                if (phase == Phase.SEEK) {
                    phase = Phase.SKEWERED;
                    phaseTicks = 0;
                    c.sendActionBar(GameConfigManager.getMessage("ability.tinmanator.kebabercycle-skewered",
                            Map.of("count", String.valueOf(skewered.size()))));
                }
            }
        }

        // Carry skewered victims pinned in front of the bike
        for (int i = 0; i < skewered.size(); i++) {
            LivingEntity v = skewered.get(i);
            if (!v.isValid() || v.isDead() || !v.getWorld().equals(world) || !Hitbox.isAlive(v)) continue;
            Location want = next.clone().add(0, 0.9, 0).add(heading.clone().multiply(1.1 + skewerSpacing * (i + 1)));
            Location vChest = v.getLocation().add(0, v.getHeight() * 0.55, 0);
            Vector pull = want.toVector().subtract(vChest.toVector());
            Interactions.applyVelocity(v, heading.clone().multiply(rideSpeed).add(pull.multiply(0.55)));
            v.setFallDistance(0);
        }

        boolean crashed = step.blocked() && (phase == Phase.SKEWERED || crashBeforeSkewer);
        boolean timedOut = (phase == Phase.SEEK && phaseTicks >= skewerWindowTicks)
                || (phase == Phase.SKEWERED && phaseTicks >= skeweredDurationTicks);
        if (crashed || timedOut) {
            detonate(hero, next.clone().add(0, 0.9, 0));
        }
    }

    private void aimBike(Motorcycle moto) {
        if (bikeDisplay == null || !bikeDisplay.isValid()) return;
        bikeDisplay.setInterpolationDelay(0);
        bikeDisplay.setTransformation(new Transformation(
                new Vector3f(0, (float) -moto.seatHeight(), 0),
                AbstractDisplayBuilder.calculateRotation(moto.modelHeading(heading)),
                new Vector3f(moto.bikeScale(), moto.bikeScale(), moto.bikeScale()),
                new Quaternionf()));
    }

    private void dismountUltBike(Hero hero) {
        if (trackedBikeId != null) {
            TinmanatorListener.untrackBike(trackedBikeId);
            trackedBikeId = null;
        }
        bikeDisplay = null;
        if (ride != null) {
            RideDisplay r = ride;
            ride = null;
            r.dismountAndRemove(hero);
        }
        hero.getAttributes().removeKnockbackTakenModifier(RIDE_KEY);
        hero.getAttributes().removeDamageTakenModifier(RIDE_KEY);
    }

    // ------------------------------------------------------------------ Explosion & Scorch

    private void detonate(Hero hero, Location center) {
        Controller c = hero.getController();
        LivingEntity self = c.getEntity();
        dismountUltBike(hero);
        skewered.clear();
        WallDetection.unstick(c);

        World w = center.getWorld();
        double s = blastRadius / 5.5;
        w.spawnParticle(Particle.EXPLOSION_EMITTER, center, (int) Math.max(1, Math.round(2 * s)), 0.7 * s, 0.5 * s, 0.7 * s, 0);
        w.spawnParticle(Particle.FLAME, center, (int) (100 * s), 1.8 * s, 1.3 * s, 1.8 * s, 0.2);
        w.spawnParticle(Particle.LARGE_SMOKE, center, (int) (60 * s), 2.0 * s, 1.4 * s, 2.0 * s, 0.08);
        blastSound.play(center);

        if (PracticeManager.isWithinPracticeBounds(hero, center)) {
            for (LivingEntity victim : Hitbox.sphere(center, blastRadius)
                    .exclude(self)
                    .excludeTeammates(self)
                    .filter(v -> PracticeManager.isWithinPracticeBounds(hero, v.getLocation()))
                    .get()) {
                hit(hero, victim)
                        .damage(damage)
                        .knockback(knockback)
                        .verticalKnockback(verticalKnockback)
                        .fromLocation(center)
                        .execute();
            }
        }

        // Scorch full solid blocks only (Redpool's scorch palette, no air carving).
        crater.scorchFullBlocks(hero, self, center.clone().add(0, -0.5, 0));

        enterHeadPhase(hero, c, self);
        c.setVelocity(new Vector(0, headLaunch, 0));
    }

    // ------------------------------------------------------------------ Head phase (with nametag)

    private static ItemStack air() {
        return new ItemStack(Material.AIR);
    }

    private static @Nullable ItemStack copy(@Nullable ItemStack item) {
        return item == null || item.getType().isAir() ? null : item.clone();
    }

    private void enterHeadPhase(Hero hero, Controller c, LivingEntity self) {
        phase = Phase.HEAD;
        phaseTicks = 0;
        bounceWait = 6;
        regrowNaturally = false;

        EntityEquipment eq = self.getEquipment();
        savedArmor = eq != null
                ? new ItemStack[]{copy(eq.getHelmet()), copy(eq.getChestplate()), copy(eq.getLeggings()), copy(eq.getBoots())}
                : null;
        savedHand = copy(c.getInventoryItem(CosmeticManager.SLOT_PRIMARY));

        c.setHelmet(air());
        c.setChestplate(air());
        c.setLeggings(air());
        c.setBoots(air());
        c.setInventoryItem(CosmeticManager.SLOT_PRIMARY, air());
        if (eq != null) eq.setItemInOffHand(air());
        c.addPotionEffect(new PotionEffect(PotionEffectType.INVISIBILITY, PotionEffect.INFINITE_DURATION, 0, false, false, false));
        setScale(self, headScale);
        hero.getAttributes().addKnockbackTakenMultiplier(HEAD_KEY, headKnockbackTaken);
        hero.getAttributes().addSpeedMultiplier(c, HEAD_KEY, headSpeed);

        HeroSkin skin = hero.getSkin();
        headDisplay = ItemDisplayBuilder.create(AbstractDisplayBuilder.canonical(headLocation(self)))
                .item(HeroSkin.modelItem(skin.getHeadOverride(), Material.SPONGE, hero.getName(), "head", skin.getId()).build())
                .transformType(ItemDisplay.ItemDisplayTransform.NONE)
                .scale(headDisplayScale)
                .smooth(1, 1)
                .spawn();
        faceHead(c);

        nametagDisplay = TextDisplayBuilder.create(nametagLocation(self))
                .text(Component.text(self.getName(), NamedTextColor.WHITE))
                .billboard(Display.Billboard.CENTER)
                .teleportDuration(1)
                .spawn();
        if (self instanceof Player p) {
            p.hideEntity(Heroes.getInstance(), nametagDisplay);
        }

        c.sendActionBar(GameConfigManager.getMessage("ability.tinmanator.kebabercycle-head"));
    }

    private void tickHead(Hero hero) {
        Controller c = hero.getController();
        LivingEntity self = c.getEntity();
        phaseTicks++;
        setScale(self, headScale);

        if (bounceWait > 0) bounceWait--;
        boolean jumping = self instanceof Player p && p.getCurrentInput().isJump();
        if (bounceWait <= 0 && !jumping && WallDetection.isGrounded(self)) {
            Vector dir = c.isSneaking() ? new Vector() : steer(c);
            c.setVelocity(dir.multiply(hopSpeed).setY(bounceVelocity));
            bounceWait = 5;
            Location at = self.getLocation();
            bounceSound.play(at, c);
            at.getWorld().spawnParticle(Particle.CRIT, at.clone().add(0, 0.1, 0), 5, 0.15, 0.05, 0.15, 0.05);
        }

        Location headAt = headLocation(self);
        if (headDisplay != null && headDisplay.isValid()) {
            headDisplay.teleport(AbstractDisplayBuilder.canonical(headAt));
            faceHead(c);
        }
        if (nametagDisplay != null && nametagDisplay.isValid()) {
            nametagDisplay.teleport(nametagLocation(self));
        }

        if (phaseTicks >= headDurationTicks) {
            regrowNaturally = true;
            deactivateNow(hero);
        }
    }

    private Location headLocation(LivingEntity self) {
        return self.getLocation().add(0, headDisplayScale * 0.5, 0);
    }

    private Location nametagLocation(LivingEntity self) {
        return self.getLocation().add(0, headDisplayScale + 0.35, 0);
    }

    private void faceHead(Controller c) {
        if (headDisplay == null || !headDisplay.isValid()) return;
        Quaternionf rot = AbstractDisplayBuilder.yawRotation(c.getLocation().getYaw() + 180f);
        float s = headDisplayScale;
        AbstractDisplayBuilder.edit(headDisplay,
                t -> new Transformation(t.getTranslation(), rot, new Vector3f(s, s, s), t.getRightRotation()));
    }

    private static void setScale(LivingEntity self, double value) {
        AttributeInstance a = self.getAttribute(Attribute.SCALE);
        if (a != null && Math.abs(a.getBaseValue() - value) > 1.0E-6) {
            a.setBaseValue(value);
        }
    }

    private static Vector steer(Controller c) {
        double yaw = Math.toRadians(c.getLocation().getYaw());
        Vector forward = new Vector(-Math.sin(yaw), 0, Math.cos(yaw));
        if (!c.isPlayer()) return forward;
        Vector axes = c.getMovementAxes();
        Vector right = new Vector(-Math.cos(yaw), 0, -Math.sin(yaw));
        Vector v = forward.multiply(axes.getZ()).add(right.multiply(axes.getX()));
        return v.lengthSquared() > 1.0E-6 ? v.normalize() : v;
    }

    private void regrow(Hero hero, Controller c, LivingEntity self) {
        Location at = self.getLocation();
        World w = at.getWorld();
        regrowSound.play(at, c);
        w.spawnParticle(Particle.POOF, at.clone().add(0, 1, 0), 16, 0.4, 0.6, 0.4, 0.05);
        w.spawnParticle(Particle.CRIT, at.clone().add(0, 1, 0), 20, 0.4, 0.6, 0.4, 0.2);

        Location center = at.clone().add(0, 1, 0);
        if (PracticeManager.isWithinPracticeBounds(hero, center)) {
            for (LivingEntity victim : Hitbox.sphere(center, regrowRadius)
                    .exclude(self)
                    .excludeTeammates(self)
                    .filter(v -> PracticeManager.isWithinPracticeBounds(hero, v.getLocation()))
                    .attackDamage(regrowDamage)
                    .get()) {
                hit(hero, victim)
                        .damage(regrowDamage)
                        .knockback(regrowKnockback)
                        .fromLocation(center)
                        .execute();
            }
        }
        c.sendActionBar(GameConfigManager.getMessage("ability.tinmanator.kebabercycle-regrow"));
    }

    // ------------------------------------------------------------------ Knockback & teardown

    @Override
    public void onKnockbackTaken(Hero hero, Entity source, Vector knockback) {
        if ((phase == Phase.SEEK || phase == Phase.SKEWERED) && ride != null && ride.isValid()) {
            if (knockback.length() < 1.2) return;
            LivingEntity player = hero.getController().getEntity();
            Vector safeKnockback = WallDetection.clampToWalls(
                    player.getWorld(), player.getBoundingBox().expand(0.15), knockback);
            ride.moveTo(ride.location().add(safeKnockback));
        }
    }

    @Override
    protected void onActiveExpired(Hero hero) {
        if (phase == Phase.HEAD) {
            regrowNaturally = true;
        }
    }

    @Override
    protected void onDeactivate(Hero hero) {
        Phase prev = phase;
        phase = Phase.NONE;
        phaseTicks = 0;
        skewered.clear();
        dismountUltBike(hero);

        if (headDisplay != null && headDisplay.isValid()) headDisplay.remove();
        headDisplay = null;
        if (nametagDisplay != null && nametagDisplay.isValid()) nametagDisplay.remove();
        nametagDisplay = null;

        StatusEffects.removeAllFrom(this);
        hero.getAttributes().removeKnockbackTakenModifier(HEAD_KEY);

        Controller c = hero.getController();
        LivingEntity self = c != null ? c.getEntity() : null;
        if (c != null) hero.getAttributes().removeSpeedModifier(c, HEAD_KEY);

        if (prev == Phase.HEAD && self != null) {
            setScale(self, hero.getAttributes().getBaseScale());
            c.removePotionEffect(PotionEffectType.INVISIBILITY);
            if (savedArmor != null) {
                c.setHelmet(savedArmor[0] != null ? savedArmor[0] : air());
                c.setChestplate(savedArmor[1] != null ? savedArmor[1] : air());
                c.setLeggings(savedArmor[2] != null ? savedArmor[2] : air());
                c.setBoots(savedArmor[3] != null ? savedArmor[3] : air());
            }
            ItemStack hand = c.getInventoryItem(CosmeticManager.SLOT_PRIMARY);
            if ((hand == null || hand.getType().isAir()) && savedHand != null) {
                c.setInventoryItem(CosmeticManager.SLOT_PRIMARY, savedHand);
            }
            boolean alive = !self.isDead() && !hero.isRespawning();
            if (alive) {
                WallDetection.unstick(c);
                if (regrowNaturally) regrow(hero, c, self);
            }
        } else if (self != null) {
            setScale(self, hero.getAttributes().getBaseScale());
        }
        savedArmor = null;
        savedHand = null;
        regrowNaturally = false;
    }

    @Override
    protected void onActiveDeath(Hero hero) {
        StatusEffects.removeAllFrom(this);
    }

    @Override
    protected void onActiveOwnerLost(Hero hero) {
        StatusEffects.removeAllFrom(this);
    }
}
