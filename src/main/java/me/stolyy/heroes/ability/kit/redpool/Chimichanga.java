package me.stolyy.heroes.ability.kit.redpool;

import io.papermc.paper.datacomponent.DataComponentTypes;
import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.ability.template.ProteanAbility;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.HeroManager;
import me.stolyy.heroes.hero.mechanics.StatusEffects;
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
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Optional;

/**
 * Chimichanga (SECONDARY deagles form, {@code cooldown_starts: RESOLVE}).
 *
 * <ul>
 *   <li><b>Normal cast:</b> throws a chimichanga that lands as an armed trap; the first enemy
 *       within {@code trigger_radius} takes damage and gets greasy feet (reversed movement for
 *       {@code greasy_time}).</li>
 *   <li><b>Sneak + cast:</b> eats the chimichanga over {@code eat_time} in {@code onTick},
 *       healing {@code heal} HP and granting {@code speed_mult} speed for {@code speed_time}.
 *       Pressing secondary again mid-eat throws it instead; swapping stances cancels eating with
 *       no cooldown spent.</li>
 * </ul>
 */
@SuppressWarnings("UnstableApiUsage")
public class Chimichanga extends BaseAbility {
    private static final Key MODEL = Key.key("minecraft", "redpool_chimichanga");
    private static final Object FAST_KEY = new Object();
    private static final Particle.DustOptions SAUCE = new Particle.DustOptions(Color.fromRGB(200, 40, 15), 1.4f);
    private static final Particle.DustOptions CHEESE = new Particle.DustOptions(Color.fromRGB(255, 200, 60), 1.1f);
    private static final Particle.DustOptions GREASE = new Particle.DustOptions(Color.fromRGB(230, 200, 120), 0.9f);

    private final double throwSpeed;
    private final double gravity;
    private final double triggerRadius;
    private final double heal;
    private final double speedMult;
    private final double greasyPush;
    private final int eatTicks;
    private final int armTicks;
    private final int trapTicks;
    private final int greasyTicks;
    private final int speedTicks;
    private final SoundEffect takeOutSound;
    private final SoundEffect throwSound;
    private final SoundEffect landSound;
    private final SoundEffect triggerSound;
    private final SoundEffect eatenSound;

    private final List<Trap> traps = new ArrayList<>();
    private final List<GreasyEffect> greasyVictims = new ArrayList<>();

    private boolean eating;
    private int eatTicksLeft;
    private @Nullable ItemDisplay eatDisplay;
    private int fastLeft = -1;

    public Chimichanga(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.throwSpeed = Configs.requireDouble(this.config, "throw_speed");
        this.gravity = Configs.requireDouble(this.config, "gravity");
        this.triggerRadius = Configs.requireDouble(this.config, "trigger_radius");
        this.heal = Configs.requireDouble(this.config, "heal");
        this.speedMult = Configs.requireDouble(this.config, "speed_mult");
        this.greasyPush = Configs.requireDouble(this.config, "greasy_push");
        this.eatTicks = ticks("eat_time");
        this.armTicks = ticks("arm_time");
        this.trapTicks = ticks("trap_time");
        this.greasyTicks = ticks("greasy_time");
        this.speedTicks = ticks("speed_time");
        this.takeOutSound = SoundEffect.optional(this.config, "visuals.take_out_sound");
        this.throwSound = SoundEffect.optional(this.config, "visuals.throw_sound");
        this.landSound = SoundEffect.optional(this.config, "visuals.land_sound");
        this.triggerSound = SoundEffect.optional(this.config, "visuals.trigger_sound");
        this.eatenSound = SoundEffect.optional(this.config, "visuals.eaten_sound");
    }

    private int ticks(String key) {
        return Math.max(1, (int) Math.round(Configs.requireDouble(this.config, key) * 20));
    }

    static Optional<Chimichanga> of(Hero hero) {
        Optional<Chimichanga> direct = hero.findAbility(Chimichanga.class);
        if (direct.isPresent()) return direct;
        if (hero.getSecondaryAbility() instanceof ProteanAbility protean
                && protean.activeForm(hero) instanceof Chimichanga chimi) {
            return Optional.of(chimi);
        }
        return Optional.empty();
    }

    static boolean isEating(Hero hero) {
        return of(hero).map(c -> c.eating).orElse(false);
    }

    @Override
    public void initialize(Hero hero) {
        super.initialize(hero);
        if (hero.getPrimaryAbility() instanceof ProteanAbility primary) {
            primary.onSwap(h -> {
                if (!isSelectedForm(h)) {
                    onFormDeselected(h);
                }
            });
        }
    }

    private boolean isSelectedForm(Hero hero) {
        return !(hero.getSecondaryAbility() instanceof ProteanAbility protean)
                || protean.activeForm(hero) == this;
    }

    private static ItemStack burritoItem() {
        ItemStack item = new ItemStack(Material.BREAD);
        item.setData(DataComponentTypes.ITEM_MODEL, MODEL);
        return item;
    }

    @Override
    protected boolean canUse(Hero hero) {
        Controller c = hero.getController();
        if (c == null || c.getEntity() == null) return false;
        return !eating && !NotDeadYet.isHeadless(hero) && super.canUse(hero);
    }

    @Override
    public void perform(Hero hero) {
        Controller c = hero.getController();
        if (c == null || c.getEntity() == null) {
            cancelDeferredCooldown();
            return;
        }
        if (c.isPlayer() && c.isSneaking()) {
            startEating(hero, c);
        } else {
            throwIt(hero);
        }
    }

    /** Pressing secondary again while eating throws the chimichanga as a trap instead. */
    @Override
    protected boolean canRecast(Hero hero) {
        return eating && !NotDeadYet.isHeadless(hero);
    }

    @Override
    protected boolean tryRecast(Hero hero) {
        stopEatDisplay();
        eating = false;
        eatTicksLeft = 0;
        throwIt(hero);
        return true;
    }

    private void startEating(Hero hero, Controller c) {
        eating = true;
        eatTicksLeft = eatTicks;
        takeOutSound.play(c.getLocation(), c);
        Location mouth = mouthLocation(c);
        eatDisplay = ItemDisplayBuilder.create(mouth)
                .item(burritoItem())
                .transformType(ItemDisplay.ItemDisplayTransform.NONE)
                .scale(0.55f)
                .smooth(1, 1)
                .spawn();
        c.sendActionBar(Component.text("Eating Chimichanga... (2 to throw, F to cancel)", NamedTextColor.GOLD));
    }

    private static Location mouthLocation(Controller c) {
        Location eye = c.getEyeLocation();
        Vector forward = eye.getDirection().normalize();
        return eye.clone().add(forward.multiply(0.55)).add(0, -0.22, 0);
    }

    private void tickEating(Hero hero) {
        Controller c = hero.getController();
        LivingEntity self = c != null ? c.getEntity() : null;
        if (self == null || self.isDead() || hero.isRespawning() || NotDeadYet.isHeadless(hero)) {
            cancelEating();
            return;
        }
        if (!isSelectedForm(hero)) {
            onFormDeselected(hero);
            return;
        }

        eatTicksLeft--;
        int elapsed = eatTicks - eatTicksLeft;
        Location mouth = mouthLocation(c);
        if (eatDisplay != null && eatDisplay.isValid()) {
            float bob = (float) (Math.sin(elapsed * 0.9) * 0.04);
            eatDisplay.teleport(AbstractDisplayBuilder.canonical(mouth.clone().add(0, bob, 0)));
            Quaternionf rot = AbstractDisplayBuilder.yawRotation(c.getLocation().getYaw() + 180f);
            AbstractDisplayBuilder.edit(eatDisplay,
                    t -> new Transformation(t.getTranslation(), rot, t.getScale(), t.getRightRotation()));
        }

        if (elapsed % 4 == 0) {
            self.getWorld().playSound(mouth, Sound.ENTITY_GENERIC_EAT, 0.7f, 1.0f);
            self.getWorld().spawnParticle(Particle.ITEM, mouth, 4, 0.08, 0.08, 0.08, 0.05, burritoItem());
            if (eatTicksLeft > 0) {
                double secs = eatTicksLeft / 20.0;
                c.sendActionBar(Component.text(String.format("Eating Chimichanga... %.1fs", secs), NamedTextColor.GOLD));
            }
        }

        if (eatTicksLeft <= 0) {
            finishEating(hero, c, self);
        }
    }

    private void finishEating(Hero hero, Controller c, LivingEntity self) {
        stopEatDisplay();
        eating = false;
        eatTicksLeft = 0;
        resolveCooldown(hero);

        AttributeInstance max = self.getAttribute(Attribute.MAX_HEALTH);
        double cap = max != null ? max.getValue() : self.getHealth();
        if (!self.isDead()) {
            self.setHealth(Math.min(cap, self.getHealth() + heal));
            RedpoolVfx.notifyHealthChanged(self);
        }
        hero.getAttributes().addSpeedMultiplier(c, FAST_KEY, speedMult);
        fastLeft = speedTicks;
        Location at = self.getLocation().add(0, 1.2, 0);
        eatenSound.play(at, c);
        self.getWorld().spawnParticle(Particle.HEART, at.clone().add(0, 0.8, 0), 3, 0.3, 0.2, 0.3, 0);
        c.sendActionBar(Component.text("Delicious. +" + (int) heal + " HP", NamedTextColor.GOLD));
    }

    private void throwIt(Hero hero) {
        Controller c = hero.getController();
        resolveCooldown(hero);
        LivingEntity self = c != null ? c.getEntity() : null;
        if (self == null) return;
        Location eye = c.getEyeLocation();
        Vector dir = eye.getDirection();
        if (dir.lengthSquared() < 1.0E-6) dir = new Vector(0, 0, 1);
        else dir = dir.normalize();
        traps.add(new Trap(hero, eye.clone().add(dir.clone().multiply(0.6)).add(0, -0.2, 0), dir.multiply(throwSpeed)));
        self.swingMainHand();
        throwSound.play(eye, c);
    }

    private void cancelEating() {
        if (!eating) return;
        eating = false;
        eatTicksLeft = 0;
        stopEatDisplay();
        cancelDeferredCooldown();
    }

    private void stopEatDisplay() {
        if (eatDisplay != null && eatDisplay.isValid()) {
            eatDisplay.remove();
        }
        eatDisplay = null;
    }

    @Override
    public void onFormDeselected(Hero hero) {
        cancelEating();
    }

    @Override
    protected void onTick(Hero hero) {
        Controller c = hero.getController();
        if (eating) {
            tickEating(hero);
        }
        if (fastLeft > 0 && --fastLeft == 0 && c != null) {
            hero.getAttributes().removeSpeedModifier(c, FAST_KEY);
        }
        Iterator<Trap> trapIt = traps.iterator();
        while (trapIt.hasNext()) {
            if (trapIt.next().tick()) trapIt.remove();
        }
        Iterator<GreasyEffect> greaseIt = greasyVictims.iterator();
        while (greaseIt.hasNext()) {
            if (greaseIt.next().tick(hero)) greaseIt.remove();
        }
    }

    @Override
    public boolean isIndependent() {
        return !traps.isEmpty() || !greasyVictims.isEmpty();
    }

    @Override
    public void onDeath(Hero hero) {
        cancelEating();
        super.onDeath(hero);
        fastLeft = -1;
        if (hero.getController() != null) {
            hero.getAttributes().removeSpeedModifier(hero.getController(), FAST_KEY);
        }
    }

    @Override
    public void onOwnerLost(Hero hero) {
        cancelEating();
        super.onOwnerLost(hero);
        fastLeft = -1;
        if (hero.getController() != null) {
            hero.getAttributes().removeSpeedModifier(hero.getController(), FAST_KEY);
        }
        for (Trap t : traps) t.remove();
        traps.clear();
        greasyVictims.clear();
    }

    private void applyGreasyFeet(LivingEntity victim) {
        if (victim instanceof Player p) {
            p.sendActionBar(Component.text("Greasy feet!", NamedTextColor.GOLD));
        }
        greasyVictims.removeIf(g -> g.victim.getUniqueId().equals(victim.getUniqueId()));
        greasyVictims.add(new GreasyEffect(victim, victim.getWorld(), greasyTicks));
    }

    private final class GreasyEffect {
        private final LivingEntity victim;
        private final World world;
        private int ticksLeft;

        GreasyEffect(LivingEntity victim, World world, int ticksLeft) {
            this.victim = victim;
            this.world = world;
            this.ticksLeft = ticksLeft;
        }

        boolean tick(Hero owner) {
            if (Bukkit.getWorld(world.getUID()) == null) return true;
            if (!victim.isValid() || victim.isDead() || !victim.getWorld().equals(world)) return true;
            Hero victimHero = HeroManager.getHero(victim);
            if (victimHero != null && (victimHero.isRespawning() || victimHero.isEliminated())) return true;
            if (!Hitbox.isAlive(victim)) return true;
            if (--ticksLeft < 0) return true;

            if (!StatusEffects.isHeld(victim)) {
                Vector wish = new Vector();
                if (victim instanceof Player p && p.isOnline() && p.getCurrentInput() != null) {
                    var in = p.getCurrentInput();
                    double yaw = Math.toRadians(p.getLocation().getYaw());
                    Vector fwd = new Vector(-Math.sin(yaw), 0, Math.cos(yaw));
                    Vector right = new Vector(-Math.cos(yaw), 0, -Math.sin(yaw));
                    if (in.isForward()) wish.add(fwd);
                    if (in.isBackward()) wish.subtract(fwd);
                    if (in.isRight()) wish.add(right);
                    if (in.isLeft()) wish.subtract(right);
                } else {
                    wish = victim.getVelocity().setY(0);
                }

                if (wish.lengthSquared() > 1.0E-4) {
                    Vector current = victim.getVelocity();
                    double horizSpeedSq = current.getX() * current.getX() + current.getZ() * current.getZ();
                    double maxWalkSpeedSq = Math.max(0.25, greasyPush * greasyPush * 2.25);
                    if (horizSpeedSq <= maxWalkSpeedSq) {
                        Vector push = wish.normalize().multiply(-greasyPush);
                        Interactions.applyVelocity(victim, new Vector(push.getX(), current.getY(), push.getZ()));
                    }
                }
            }

            if (ticksLeft % 3 == 0 && PracticeManager.isWithinPracticeBounds(owner, victim.getLocation())) {
                world.spawnParticle(Particle.DUST, victim.getLocation().add(0, 0.1, 0), 3, 0.25, 0.02, 0.25, 0, GREASE);
            }
            return false;
        }
    }

    private final class Trap {
        private final Hero owner;
        private final World world;
        private final ItemDisplay display;
        private Location at;
        private final Vector vel;
        private int age;
        private int landedAt = -1;
        private float spin;

        Trap(Hero owner, Location from, Vector vel) {
            this.owner = owner;
            this.world = from.getWorld();
            this.at = from.clone();
            this.vel = vel;
            this.display = ItemDisplayBuilder.create(from)
                    .item(burritoItem())
                    .transformType(ItemDisplay.ItemDisplayTransform.NONE)
                    .smooth(1, 1)
                    .spawn();
            this.display.setTransformation(pose(0, 0.9f));
        }

        private Transformation pose(float yaw, float scale) {
            return new Transformation(new Vector3f(0, 6.5f / 16f * scale, 0), new Quaternionf().rotationY(yaw),
                    new Vector3f(scale), new Quaternionf());
        }

        boolean tick() {
            age++;
            if (Bukkit.getWorld(world.getUID()) == null || !display.isValid()) {
                remove();
                return true;
            }
            if (landedAt < 0) {
                vel.setY(vel.getY() - gravity);
                double speed = vel.length();
                RayTraceResult hit = speed > 1.0E-6
                        ? world.rayTraceBlocks(at, vel.clone().multiply(1.0 / speed), speed + 0.05, FluidCollisionMode.NEVER, true)
                        : null;
                if (hit != null) {
                    at = hit.getHitPosition().toLocation(world);
                    if (hit.getHitBlockFace() != null && hit.getHitBlockFace().getModY() <= 0) {
                        RayTraceResult down = world.rayTraceBlocks(
                                at.clone().add(hit.getHitBlockFace().getDirection().multiply(0.2)),
                                new Vector(0, -1, 0), 30, FluidCollisionMode.NEVER, true);
                        if (down != null) at = down.getHitPosition().toLocation(world);
                    }
                    if (!PracticeManager.isWithinPracticeBounds(owner, at)) {
                        remove();
                        return true;
                    }
                    landedAt = age;
                    landSound.play(at);
                    world.spawnParticle(Particle.DUST, at.clone().add(0, 0.1, 0),
                            12, triggerRadius * 0.4, 0.05, triggerRadius * 0.4, 0, SAUCE);
                    move(at, 0);
                    return false;
                }
                at.add(vel);
                if (!PracticeManager.isWithinPracticeBounds(owner, at) || age > 80) {
                    remove();
                    return true;
                }
                spin += 0.6f;
                move(at, spin);
                return false;
            }

            int sat = age - landedAt;
            if (sat % 8 == 0 && PracticeManager.isWithinPracticeBounds(owner, at)) {
                for (int i = 0; i < 6; i++) {
                    double a = Math.random() * Math.PI * 2;
                    double r = triggerRadius * Math.sqrt(Math.random());
                    Location puddle = at.clone().add(Math.cos(a) * r, 0.08, Math.sin(a) * r);
                    if (PracticeManager.isWithinPracticeBounds(owner, puddle)) {
                        world.spawnParticle(Particle.DUST, puddle, 1, 0, 0, 0, 0, i % 3 == 0 ? CHEESE : GREASE);
                    }
                }
            }
            if (sat >= armTicks) {
                Controller c = owner.getController();
                LivingEntity self = c != null ? c.getEntity() : null;
                if (self != null) {
                    for (LivingEntity v : Hitbox.sphere(at.clone().add(0, 0.4, 0), triggerRadius)
                            .exclude(self)
                            .excludeTeammates(self)
                            .filter(victim -> PracticeManager.isWithinPracticeBounds(owner, victim.getLocation()))
                            .get()) {
                        trigger(v);
                        remove();
                        return true;
                    }
                }
            }
            if (sat >= trapTicks) {
                world.spawnParticle(Particle.SMOKE, at.clone().add(0, 0.2, 0), 6, 0.15, 0.05, 0.15, 0.01);
                remove();
                return true;
            }
            return false;
        }

        private void move(Location loc, float yaw) {
            display.teleport(AbstractDisplayBuilder.canonical(loc));
            display.setInterpolationDelay(0);
            display.setInterpolationDuration(1);
            display.setTransformation(pose(yaw, 0.9f));
        }

        private void trigger(LivingEntity victim) {
            Location center = at.clone().add(0, 0.4, 0);
            world.spawnParticle(Particle.DUST, center, 30, 0.5, 0.4, 0.5, 0, SAUCE);
            world.spawnParticle(Particle.DUST, center, 20, 0.5, 0.3, 0.5, 0, CHEESE);
            world.spawnParticle(Particle.ITEM, center, 15, 0.3, 0.3, 0.3, 0.1, burritoItem());
            triggerSound.play(center);
            if (hit(owner, victim).damage(damage).knockback(0).execute()) {
                applyGreasyFeet(victim);
            }
        }

        void remove() {
            if (display.isValid()) display.remove();
        }
    }
}
