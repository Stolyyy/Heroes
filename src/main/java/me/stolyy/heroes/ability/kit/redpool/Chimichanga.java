package me.stolyy.heroes.ability.kit.redpool;

import io.papermc.paper.datacomponent.DataComponentTypes;
import me.stolyy.heroes.Heroes;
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
import me.stolyy.heroes.util.GameConfigManager;
import me.stolyy.heroes.vfx.cosmetic.CosmeticManager;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.AbstractDisplayBuilder;
import me.stolyy.heroes.vfx.effect.ItemDisplayBuilder;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import net.kyori.adventure.key.Key;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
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
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Chimichanga (SECONDARY deagles form, {@code cooldown_starts: RESOLVE}). Pressing it pulls a
 * chimichanga out into the gun hand: the slot-0 {@code STICK} takes the chimichanga item model (so
 * the held-use input keeps working) and the deagles hold fire. Then:
 *
 * <ul>
 *   <li><b>Hold right-click:</b> eats it. Progress builds while use is held and restarts when it is
 *       released; after {@code eat_time} he heals {@code heal} HP and gains {@code speed_mult}
 *       speed for {@code speed_time}. While chewing he moves at {@code eat_move_mult}.</li>
 *   <li><b>Press it again:</b> throws it as a trap; the first enemy within {@code trigger_radius}
 *       takes damage and gets greasy feet (reversed movement for {@code greasy_time}).</li>
 * </ul>
 *
 * Swapping to the katanas, dying, or leaving with it out puts it away uneaten with no cooldown.
 * Bots cannot hold right-click, so they throw it on the first press. The prompt and eat progress
 * show on the primary action bar through {@link RedpoolPrimary#holdTrigger}.
 */
@SuppressWarnings("UnstableApiUsage")
public class Chimichanga extends BaseAbility {
    private static final Key MODEL = Key.key("minecraft", "redpool_chimichanga");
    private static final Object FAST_KEY = new Object();
    private static final Object EAT_SLOW_KEY = new Object();
    private static final Particle.DustOptions SAUCE = new Particle.DustOptions(Color.fromRGB(200, 40, 15), 1.4f);
    private static final Particle.DustOptions CHEESE = new Particle.DustOptions(Color.fromRGB(255, 200, 60), 1.1f);
    private static final Particle.DustOptions GREASE = new Particle.DustOptions(Color.fromRGB(230, 200, 120), 0.9f);

    private final double throwSpeed;
    private final double gravity;
    private final double triggerRadius;
    private final double heal;
    private final double speedMult;
    private final double eatMoveMult;
    private final double greasyPush;
    private final int eatTicks;
    private final int armTicks;
    private final int trapTicks;
    private final int greasyTicks;
    private final int speedTicks;
    private final SoundEffect takeOutSound;
    private final SoundEffect eatSound;
    private final SoundEffect throwSound;
    private final SoundEffect landSound;
    private final SoundEffect triggerSound;
    private final SoundEffect eatenSound;

    private final List<Trap> traps = new ArrayList<>();
    private final List<GreasyEffect> greasyVictims = new ArrayList<>();

    private boolean out;
    private int eatTicksHeld;
    private int fastLeft = -1;

    public Chimichanga(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.throwSpeed = Configs.requireDouble(this.config, "throw_speed");
        this.gravity = Configs.requireDouble(this.config, "gravity");
        this.triggerRadius = Configs.requireDouble(this.config, "trigger_radius");
        this.heal = Configs.requireDouble(this.config, "heal");
        this.speedMult = Configs.requireDouble(this.config, "speed_mult");
        this.eatMoveMult = Configs.requireDouble(this.config, "eat_move_mult");
        this.greasyPush = Configs.requireDouble(this.config, "greasy_push");
        this.eatTicks = ticks("eat_time");
        this.armTicks = ticks("arm_time");
        this.trapTicks = ticks("trap_time");
        this.greasyTicks = ticks("greasy_time");
        this.speedTicks = ticks("speed_time");
        this.takeOutSound = SoundEffect.optional(this.config, "visuals.take_out_sound");
        this.eatSound = SoundEffect.optional(this.config, "visuals.eat_sound");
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

    /** True while the chimichanga is in his hand: the deagles hold fire. */
    static boolean isOut(Hero hero) {
        return of(hero).map(c -> c.out).orElse(false);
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
        return !NotDeadYet.isHeadless(hero) && super.canUse(hero);
    }

    /** First press: out it comes (bots throw it straight away). */
    @Override
    public void perform(Hero hero) {
        Controller c = hero.getController();
        takeOutSound.play(c.getLocation(), c);
        if (!c.isPlayer()) {
            throwIt(hero);
            return;
        }
        out = true;
        eatTicksHeld = 0;
        showInHand(c);
        holdTrigger(hero);
    }

    /** Second press while it is out: throw it. */
    @Override
    protected boolean canRecast(Hero hero) {
        return out;
    }

    @Override
    protected boolean tryRecast(Hero hero) {
        throwIt(hero);
        return true;
    }

    private static void showInHand(Controller c) {
        ItemStack held = c.getInventoryItem(CosmeticManager.SLOT_PRIMARY);
        if (!MODEL.equals(held.getData(DataComponentTypes.ITEM_MODEL))) {
            held.setData(DataComponentTypes.ITEM_MODEL, MODEL);
        }
        if (!Boolean.FALSE.equals(held.getData(DataComponentTypes.ENCHANTMENT_GLINT_OVERRIDE))) {
            held.setData(DataComponentTypes.ENCHANTMENT_GLINT_OVERRIDE, false);
        }
    }

    private void holdTrigger(Hero hero) {
        String status = GameConfigManager.getMessageString(eatTicksHeld > 0
                ? "ability.redpool.chimichanga-eating"
                : "ability.redpool.chimichanga-out");
        // One tick of slack so the window cannot lapse between two refreshes.
        long ms = (eatTicks - eatTicksHeld + 1) * Heroes.MS_PER_TICK;
        hero.requireAbility(RedpoolPrimary.class).holdTrigger(status, ms);
    }

    private static Location mouthLocation(Controller c) {
        Location eye = c.getEyeLocation();
        Vector forward = eye.getDirection().normalize();
        return eye.clone().add(forward.multiply(0.55)).add(0, -0.22, 0);
    }

    private void tickOut(Hero hero) {
        Controller c = hero.getController();
        if (c.getEntity().isDead() || hero.isRespawning() || NotDeadYet.isHeadless(hero) || !isSelectedForm(hero)) {
            putAwayUneaten(hero);
            return;
        }
        showInHand(c);

        if (c.isUseHeld()) {
            if (eatTicksHeld == 0) {
                hero.getAttributes().addSpeedMultiplier(c, EAT_SLOW_KEY, eatMoveMult);
            }
            eatTicksHeld++;
            if (eatTicksHeld % 4 == 0) {
                Location mouth = mouthLocation(c);
                eatSound.play(mouth, c);
                mouth.getWorld().spawnParticle(Particle.ITEM, mouth, 4, 0.08, 0.08, 0.08, 0.05, burritoItem());
            }
            if (eatTicksHeld >= eatTicks) {
                finishEating(hero, c);
                return;
            }
        } else if (eatTicksHeld > 0) {
            stopChewing(hero);
        }
        holdTrigger(hero);
    }

    private void finishEating(Hero hero, Controller c) {
        putAway(hero);
        resolveCooldown(hero);

        LivingEntity self = c.getEntity();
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
        c.sendActionBar(GameConfigManager.getMessage("ability.redpool.chimichanga-eaten",
                Map.of("heal", String.valueOf((int) heal))));
    }

    private void throwIt(Hero hero) {
        putAway(hero);
        resolveCooldown(hero);
        Controller c = hero.getController();
        Location eye = c.getEyeLocation();
        Vector dir = eye.getDirection();
        if (dir.lengthSquared() < 1.0E-6) dir = new Vector(0, 0, 1);
        else dir = dir.normalize();
        traps.add(new Trap(hero, eye.clone().add(dir.clone().multiply(0.6)).add(0, -0.2, 0), dir.multiply(throwSpeed)));
        c.swingMainHand();
        throwSound.play(eye, c);
    }

    /** Ends the chewing slow and resets eat progress (vanilla eating restarts when you let go). */
    private void stopChewing(Hero hero) {
        eatTicksHeld = 0;
        Controller c = hero.getController();
        if (c != null) hero.getAttributes().removeSpeedModifier(c, EAT_SLOW_KEY);
    }

    /** Back to the deagle: clears the held model, the chewing slow and the held trigger. */
    private void putAway(Hero hero) {
        if (!out) return;
        out = false;
        stopChewing(hero);
        Controller c = hero.getController();
        ItemStack held = c != null ? c.getInventoryItem(CosmeticManager.SLOT_PRIMARY) : null;
        if (held != null) {
            held.resetData(DataComponentTypes.ITEM_MODEL);
        }
        RedpoolPrimary primary = hero.requireAbility(RedpoolPrimary.class);
        primary.releaseTrigger();
        TwinDeagles guns = primary.deagles();
        if (guns != null) guns.resync();
    }

    /** Swapped to the katanas, ulted, died or left with it out: it goes away uneaten, no cooldown. */
    void putAwayUneaten(Hero hero) {
        if (!out) return;
        putAway(hero);
        cancelDeferredCooldown();
    }

    @Override
    public void onFormDeselected(Hero hero) {
        putAwayUneaten(hero);
    }

    @Override
    protected void onTick(Hero hero) {
        if (out) {
            tickOut(hero);
        }
        if (fastLeft > 0 && --fastLeft == 0) {
            hero.getAttributes().removeSpeedModifier(hero.getController(), FAST_KEY);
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
        putAwayUneaten(hero);
        super.onDeath(hero);
        fastLeft = -1;
        if (hero.getController() != null) {
            hero.getAttributes().removeSpeedModifier(hero.getController(), FAST_KEY);
        }
    }

    @Override
    public void onOwnerLost(Hero hero) {
        putAwayUneaten(hero);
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
        Hero victimHero = HeroManager.getHero(victim);
        if (victimHero != null) {
            victimHero.getController().sendActionBar(GameConfigManager.getMessage("ability.redpool.greasy-feet"));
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
                LivingEntity self = owner.getController().getEntity();
                for (LivingEntity v : Hitbox.sphere(at.clone().add(0, 0.4, 0), triggerRadius)
                        .exclude(self)
                        .excludeTeammates(self)
                        .filter(victim -> PracticeManager.isWithinPracticeBounds(owner, victim.getLocation()))
                        .harmless()
                        .get()) {
                    trigger(v);
                    remove();
                    return true;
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
