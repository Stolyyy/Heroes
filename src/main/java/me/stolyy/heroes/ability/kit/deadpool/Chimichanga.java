package me.stolyy.heroes.ability.kit.deadpool;

import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.Consumable;
import io.papermc.paper.datacomponent.item.FoodProperties;
import io.papermc.paper.datacomponent.item.consumable.ItemUseAnimation;
import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.HeroManager;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.CosmeticManager;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Color;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Chimichanga (Redpool's deagle-stance secondary, {@code cooldown_starts: RESOLVE}). Press it and he pulls a
 * chimichanga out - it goes in his gun hand. Then:
 * <ul>
 *   <li><b>Right-click: eat it</b> (vanilla eating, {@code eat_time}; getting hit doesn't stop him) - he heals
 *   {@code heal} and gets {@code speed_mult} speed for {@code speed_time}.</li>
 *   <li><b>Press it again: throw it</b> - fast and flat ({@code throw_speed}, {@code gravity}); where it lands it
 *   sits as a trap ({@code trap_time}, armed after {@code arm_time}). The first enemy within {@code trigger_radius}
 *   gets splattered ({@code damage}) and greasy feet: for {@code greasy_time} their movement keys run backwards.</li>
 * </ul>
 * The cooldown starts when it's thrown or eaten. The model is a burrito (Hero4Pack {@code redpool_chimichanga}).
 */
public class Chimichanga extends BaseAbility {
    private static final Key MODEL = Key.key("minecraft", "redpool_chimichanga");
    private static final NamespacedKey FOOD_TAG = new NamespacedKey("heroes", "redpool_chimichanga");
    private static final Object FAST_KEY = new Object();
    private static final Particle.DustOptions SAUCE = new Particle.DustOptions(Color.fromRGB(200, 40, 15), 1.4f);
    private static final Particle.DustOptions CHEESE = new Particle.DustOptions(Color.fromRGB(255, 200, 60), 1.1f);
    private static final Particle.DustOptions GREASE = new Particle.DustOptions(Color.fromRGB(230, 200, 120), 0.9f);
    /** Whose chimichanga is in their hand right now (the deagles stay quiet, and the eat event finds us). */
    private static final Map<UUID, Chimichanga> OUT = new HashMap<>();

    private final double throwSpeed, gravity, triggerRadius, heal, speedMult, greasyPush;
    private final float eatSeconds;
    private final int armTicks, trapTicks, greasyTicks, speedTicks;
    private final SoundEffect takeOutSound, throwSound, landSound, triggerSound, eatenSound;

    private final List<Trap> traps = new ArrayList<>();
    private ItemStack savedHand;
    private boolean foodOut;
    private int fastLeft = -1;

    public Chimichanga(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.throwSpeed = Configs.requireDouble(this.config, "throw_speed");
        this.gravity = Configs.requireDouble(this.config, "gravity");
        this.triggerRadius = Configs.requireDouble(this.config, "trigger_radius");
        this.heal = Configs.requireDouble(this.config, "heal");
        this.speedMult = Configs.requireDouble(this.config, "speed_mult");
        this.greasyPush = Configs.requireDouble(this.config, "greasy_push");
        this.eatSeconds = (float) Configs.requireDouble(this.config, "eat_time");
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

    // ------------------------------------------------------------------ in the hand

    /** His chimichanga's out (the deagles hold fire). */
    static boolean isOut(Hero hero) {
        Controller c = hero.getController();
        return c != null && c.getUniqueId() != null && OUT.containsKey(c.getUniqueId());
    }

    static boolean isChimichanga(@Nullable ItemStack item) {
        return item != null && item.hasItemMeta()
                && item.getItemMeta().getPersistentDataContainer().has(FOOD_TAG, PersistentDataType.BYTE);
    }

    /** From DeadpoolListener: he finished eating the chimichanga in his hand. */
    static void eaten(Player player) {
        Chimichanga chimi = OUT.get(player.getUniqueId());
        Hero hero = HeroManager.getHero(player);
        if (chimi != null && hero != null) chimi.ate(hero);
    }

    private ItemStack food() {
        ItemStack food = new ItemStack(Material.BREAD);
        food.setData(DataComponentTypes.ITEM_MODEL, MODEL);
        food.setData(DataComponentTypes.CUSTOM_NAME, Component.text("Chimichanga", NamedTextColor.GOLD).decoration(TextDecoration.ITALIC, false));
        food.setData(DataComponentTypes.FOOD, FoodProperties.food().nutrition(0).saturation(0f).canAlwaysEat(true).build());
        food.setData(DataComponentTypes.CONSUMABLE, Consumable.consumable().consumeSeconds(eatSeconds).animation(ItemUseAnimation.EAT).build());
        food.editMeta(m -> m.getPersistentDataContainer().set(FOOD_TAG, PersistentDataType.BYTE, (byte) 1));
        return food;
    }

    private static ItemStack look() {
        ItemStack i = new ItemStack(Material.BREAD);
        i.setData(DataComponentTypes.ITEM_MODEL, MODEL);
        return i;
    }

    /** First press: out it comes. */
    @Override
    public void perform(Hero hero) {
        Controller c = hero.getController();
        if (c == null || c.getEntity() == null) return;
        ItemStack hand = c.getInventoryItem(CosmeticManager.SLOT_PRIMARY);
        savedHand = hand != null && !hand.getType().isAir() && !isChimichanga(hand) ? hand.clone() : savedHand;
        c.setInventoryItem(CosmeticManager.SLOT_PRIMARY, food());
        foodOut = true;
        OUT.put(c.getUniqueId(), this);
        takeOutSound.play(c.getLocation(), c);
        c.sendActionBar(Component.text("Right-click to eat it - press 2 again to throw it", NamedTextColor.GOLD));
        if (!c.isPlayer()) throwIt(hero); // bots can't right-click: they just throw it
    }

    /** Second press while it's out: throw it. */
    @Override
    protected boolean canRecast(Hero hero) {
        return foodOut;
    }

    @Override
    protected boolean tryRecast(Hero hero) {
        throwIt(hero);
        return true;
    }

    private void throwIt(Hero hero) {
        Controller c = hero.getController();
        putBack(hero);
        resolveCooldown(hero);
        if (c == null || c.getEntity() == null) return;
        Location eye = c.getEyeLocation();
        Vector dir = eye.getDirection().normalize();
        traps.add(new Trap(hero, eye.clone().add(dir.clone().multiply(0.6)).add(0, -0.2, 0), dir.multiply(throwSpeed)));
        c.getEntity().swingMainHand();
        throwSound.play(eye, c);
    }

    private void ate(Hero hero) {
        if (!foodOut) return;
        Controller c = hero.getController();
        putBack(hero);
        resolveCooldown(hero);
        LivingEntity self = c != null ? c.getEntity() : null;
        if (self == null) return;
        AttributeInstance max = self.getAttribute(Attribute.MAX_HEALTH);
        double cap = max != null ? max.getValue() : self.getHealth();
        if (!self.isDead()) self.setHealth(Math.min(cap, self.getHealth() + heal));
        hero.getAttributes().addSpeedMultiplier(c, FAST_KEY, speedMult);
        fastLeft = speedTicks;
        Location at = self.getLocation().add(0, 1.2, 0);
        eatenSound.play(at, c);
        self.getWorld().spawnParticle(Particle.HEART, at.clone().add(0, 0.8, 0), 3, 0.3, 0.2, 0.3, 0);
        c.sendActionBar(Component.text("Delicious. +" + (int) heal + " HP", NamedTextColor.GOLD));
    }

    /** The deagle goes back in his hand. */
    private void putBack(Hero hero) {
        foodOut = false;
        Controller c = hero.getController();
        if (c == null) return;
        if (c.getUniqueId() != null) OUT.remove(c.getUniqueId());
        ItemStack hand = c.getInventoryItem(CosmeticManager.SLOT_PRIMARY);
        if ((hand == null || hand.getType().isAir() || isChimichanga(hand)) && savedHand != null) {
            c.setInventoryItem(CosmeticManager.SLOT_PRIMARY, savedHand);
        }
        savedHand = null;
        hero.findAbility(TwinDeagles.class).ifPresent(TwinDeagles::resync);
    }

    /** Swapped to the katanas (or died) with it out: it goes away uneaten, no cooldown. */
    private void cancel(Hero hero) {
        if (!foodOut) return;
        putBack(hero);
        resolveMissCooldown();
    }

    @Override
    protected void onTick(Hero hero) {
        Controller c = hero.getController();
        if (foodOut && RedpoolStance.katanas(hero)) cancel(hero);
        if (fastLeft > 0 && --fastLeft == 0 && c != null) hero.getAttributes().removeSpeedModifier(c, FAST_KEY);
        Iterator<Trap> it = traps.iterator();
        while (it.hasNext()) if (it.next().tick()) it.remove();
    }

    @Override
    public boolean isIndependent() {
        return !traps.isEmpty(); // traps already out stay out
    }

    @Override
    public void onDeath(Hero hero) {
        super.onDeath(hero);
        cancel(hero);
        fastLeft = -1;
        if (hero.getController() != null) hero.getAttributes().removeSpeedModifier(hero.getController(), FAST_KEY);
    }

    @Override
    public void onOwnerLost(Hero hero) {
        super.onOwnerLost(hero);
        cancel(hero);
        for (Trap t : traps) t.remove();
        traps.clear();
    }

    // ------------------------------------------------------------------ the trap

    private final class Trap {
        private final Hero owner;
        private final World world;
        private final ItemDisplay display;
        private Location at;
        private final Vector vel;
        private int age, landedAt = -1;
        private float spin;

        Trap(Hero owner, Location from, Vector vel) {
            this.owner = owner;
            this.world = from.getWorld();
            this.at = from.clone();
            this.vel = vel;
            Location spot = from.clone();
            spot.setYaw(0);
            spot.setPitch(0);
            this.display = world.spawn(spot, ItemDisplay.class, d -> {
                d.setPersistent(false);
                d.setItemStack(look());
                d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
                d.setTeleportDuration(1);
                d.setTransformation(pose(0, 0.9f));
            });
        }

        /** The burrito model sits on its bottom face (model y 0..3), centred: lift it so it rests on its spot. */
        private Transformation pose(float yaw, float scale) {
            return new Transformation(new Vector3f(0, 6.5f / 16f * scale, 0), new Quaternionf().rotationY(yaw),
                    new Vector3f(scale), new Quaternionf());
        }

        /** Returns true when it's done. */
        boolean tick() {
            age++;
            if (!display.isValid()) return true;
            if (landedAt < 0) { // flying
                vel.setY(vel.getY() - gravity);
                RayTraceResult hit = world.rayTraceBlocks(at, vel.clone().normalize(), vel.length() + 0.05, FluidCollisionMode.NEVER, true);
                if (hit != null) {
                    at = hit.getHitPosition().toLocation(world);
                    if (hit.getHitBlockFace() != null && hit.getHitBlockFace().getModY() <= 0) { // hit a wall: drop down it
                        RayTraceResult down = world.rayTraceBlocks(at.clone().add(hit.getHitBlockFace().getDirection().multiply(0.2)), new Vector(0, -1, 0), 30, FluidCollisionMode.NEVER, true);
                        if (down != null) at = down.getHitPosition().toLocation(world);
                    }
                    landedAt = age;
                    landSound.play(at);
                    world.spawnParticle(Particle.DUST, at.clone().add(0, 0.1, 0), 12, triggerRadius * 0.4, 0.05, triggerRadius * 0.4, 0, SAUCE);
                    move(at, 0);
                    return false;
                }
                at.add(vel);
                spin += 0.6f;
                move(at, spin);
                if (age > 80) { // fell off the map
                    remove();
                    return true;
                }
                return false;
            }
            int sat = age - landedAt;
            if (sat % 8 == 0) { // a greasy puddle around it, showing how far it reaches
                for (int i = 0; i < 6; i++) {
                    double a = Math.random() * Math.PI * 2, r = triggerRadius * Math.sqrt(Math.random());
                    world.spawnParticle(Particle.DUST, at.clone().add(Math.cos(a) * r, 0.08, Math.sin(a) * r), 1, 0, 0, 0, 0, i % 3 == 0 ? CHEESE : GREASE);
                }
            }
            if (sat >= armTicks) {
                LivingEntity self = owner.getController() != null ? owner.getController().getEntity() : null;
                for (LivingEntity v : Hitbox.sphere(at.clone().add(0, 0.4, 0), triggerRadius).exclude(self).excludeTeammates(self).get()) {
                    trigger(v);
                    remove();
                    return true;
                }
            }
            if (sat >= trapTicks) { // it went cold
                world.spawnParticle(Particle.SMOKE, at.clone().add(0, 0.2, 0), 6, 0.15, 0.05, 0.15, 0.01);
                remove();
                return true;
            }
            return false;
        }

        private void move(Location l, float yaw) {
            Location spot = l.clone();
            spot.setYaw(0);
            spot.setPitch(0);
            display.teleport(spot);
            display.setInterpolationDelay(0);
            display.setInterpolationDuration(1);
            display.setTransformation(pose(yaw, 0.9f));
        }

        /** SPLAT - hot sauce everywhere, and greasy feet. */
        private void trigger(LivingEntity victim) {
            Location c = at.clone().add(0, 0.4, 0);
            world.spawnParticle(Particle.DUST, c, 30, 0.5, 0.4, 0.5, 0, SAUCE);
            world.spawnParticle(Particle.DUST, c, 20, 0.5, 0.3, 0.5, 0, CHEESE);
            world.spawnParticle(Particle.ITEM, c, 15, 0.3, 0.3, 0.3, 0.1, look());
            triggerSound.play(c);
            hit(owner, victim).damage(damage).knockback(0).execute();
            greasyFeet(victim);
        }

        /**
         * For greasy_time their movement keys run backwards: every tick whatever way they're trying to go, they're
         * shoved the other way (real players by their keys; bots by where they're heading).
         */
        private void greasyFeet(LivingEntity victim) {
            if (victim instanceof Player p) p.sendActionBar(Component.text("Greasy feet!", NamedTextColor.GOLD));
            int[] left = {greasyTicks};
            me.stolyy.heroes.Heroes plugin = me.stolyy.heroes.Heroes.getInstance();
            org.bukkit.Bukkit.getScheduler().runTaskTimer(plugin, task -> {
                if (!victim.isValid() || victim.isDead() || --left[0] < 0) {
                    task.cancel();
                    return;
                }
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
                if (wish.lengthSquared() > 1e-4) {
                    Vector push = wish.normalize().multiply(-greasyPush);
                    victim.setVelocity(new Vector(push.getX(), victim.getVelocity().getY(), push.getZ()));
                }
                if (left[0] % 3 == 0) world.spawnParticle(Particle.DUST, victim.getLocation().add(0, 0.1, 0), 3, 0.25, 0.02, 0.25, 0, GREASE);
            }, 1L, 1L);
        }

        void remove() {
            if (display.isValid()) display.remove();
        }
    }
}
