package me.stolyy.heroes.ability.kit.deadpool;

import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.Consumable;
import io.papermc.paper.datacomponent.item.FoodProperties;
import io.papermc.paper.datacomponent.item.consumable.ItemUseAnimation;
import me.stolyy.heroes.ability.kit.KitStatus;
import me.stolyy.heroes.ability.kit.sgt.Parry;
import me.stolyy.heroes.ability.template.Projectile;
import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.game.GameManager;
import me.stolyy.heroes.game.SpawnProtection;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.HeroManager;
import me.stolyy.heroes.hero.mechanics.StatusEffects;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.physics.Interactions;
import me.stolyy.heroes.physics.Pull;
import me.stolyy.heroes.physics.VectorUtil;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.CosmeticManager;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.AbstractDisplayBuilder;
import me.stolyy.heroes.vfx.effect.ItemBuilder;
import me.stolyy.heroes.vfx.effect.ItemDisplayBuilder;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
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
import org.bukkit.block.BlockFace;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.MemoryConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;
import org.joml.Quaternionf;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Bag of Tricks (SECONDARY). With a {@code cycle} list the items come out in that order, round and round: the
 * secondary slot shows what's in the bag now and the "In the Bag" card at the end of the hotbar ({@link BagCard})
 * shows what comes after it. Press the secondary to use it - the cooldown starts and the cycle moves on. What's in
 * the bag also picks his ult ({@link DeadpoolUlt}), and using the ult moves the cycle on too. Without a
 * {@code cycle}, the next item is rolled ({@code weights}; with {@code no_repeats} never the same twice running).
 * Only the items in the cycle ever come out; the others' sections are still read so they can be swapped in.
 * <ul>
 *   <li><b>Chimichanga</b> ({@code chimichanga.*}): goes into your hand and you really have to eat it - hold
 *       right-click for {@code eat_time}, slowed like any eating. Eaten: +{@code heal} HP and
 *       {@code speed_multiplier} speed for {@code speed_time}. With {@code interrupt_on_hit} getting hit while
 *       chewing makes you stop (try again). Press the secondary again to put it back uneaten (it stays next).</li>
 *   <li><b>Katana</b> ({@code katana.*}): Katana Pop - a lunge that pops whoever it slices straight up.</li>
 *   <li><b>Shotgun</b> ({@code shotgun.*}): one blast into a cone in front, harder up close
 *       ({@code damage_near}/{@code damage_far}, {@code knockback_near}/{@code knockback_far}), and it kicks you
 *       back the other way ({@code recoil}) - aim down for a rocket jump.</li>
 *   <li><b>Grenade</b> ({@code grenade.*}): Skullfire's grenade, thrown.</li>
 *   <li><b>Banana Peel</b> ({@code banana.*}): thrown in an arc; where it lands it lies in wait for
 *       {@code duration}. The first enemy to step on it slips - feet out from under them
 *       ({@code slip_lift} up, {@code slip_push} the way they were facing), {@code slip_damage}, stunned for
 *       {@code slip_stun}. At most {@code max_peels} lie around at once (the oldest goes).</li>
 *   <li><b>Cake</b> ({@code cake.*}): Cake Monster's cake, thrown - if it hits someone, the bag resets on the spot.</li>
 *   <li><b>Rocket Launcher</b> ({@code rocket.*}): Railgunner's rocket. The blast throws Deadpool too - rocket jumps.</li>
 *   <li><b>Throwing Knives</b> ({@code knives.*}): a fan of knives (Dio's throw, the boss knife model).</li>
 *   <li><b>Grappling Hook</b> ({@code hook.*}): reaches {@code range} instantly - hook a wall and you're yanked to
 *       it ({@code pull_speed}, at most {@code max_pull_time}); hook an enemy and they're yanked to you
 *       ({@code yank}, {@code yank_lift}, {@code damage}).</li>
 *   <li><b>Shield</b> ({@code shield.*}): Sgt's shield - a real Sgt Parry (same block window and empowered next
 *       ability), with the shield in his off hand while it's up.</li>
 *   <li><b>Powder Keg</b> ({@code barrel.*}): Gravy Jones' barrel (as big as his, {@code scale}), thrown; it sits
 *       there for {@code duration} with {@code hp} HP. Each deagle bullet through it (within {@code hit_radius} of
 *       its sides) takes 1, the shotgun {@code shotgun_damage}; at 0 it blows, damaging and launching enemies
 *       within {@code explosion_radius} and launching Deadpool too if he's close ({@code self_launch}).
 *       {@code model_*} are the barrel model's measurements at scale 1 (Gravy's numbers).</li>
 *   <li><b>Arm Rocket</b> ({@code arm.*}): he slices his own left arm off with a katana and fires it - a red fist,
 *       trailing blood ({@code speed}, {@code gravity}, {@code range}). A direct hit deals {@code damage} /
 *       {@code knockback}; it bursts ({@code explosion_*}) into a blood puddle ({@code puddle_radius},
 *       {@code puddle_time}) that slows enemies in it ({@code puddle_slowness}). For {@code one_arm_time} he has
 *       only his right deagle - every shot in one lane, but no Double Tap - then the arm grows back.</li>
 *   <li><b>Fire Extinguisher</b> ({@code extinguisher.*}): sprays foam where he aims for {@code duration}. Enemies in
 *       the spray ({@code range}, {@code cone_radius}) get shoved ({@code push} every {@code push_interval} ticks),
 *       and the spray shoves him the other way ({@code thrust}, up to {@code max_speed}) - point it down to float.</li>
 *   <li><b>Jetpack</b> ({@code jetpack.*}): {@code duration} of flight toward where he looks ({@code speed}, plus
 *       {@code lift}), but it sputters: any tick it can cut out ({@code sputter_chance}) for {@code sputter_time},
 *       dropping him, before catching again.</li>
 * </ul>
 */
public class BagOfTricks extends BaseAbility {
    private static final NamespacedKey FOOD_TAG = new NamespacedKey("heroes", "deadpool_chimichanga");
    private static final Object SPEED_KEY = new Object();

    enum Item {
        CHIMICHANGA("Chimichanga", 0xF2A93B, "bread"),
        KATANA("Katana", 0xD8D8E0, "deadpool_katana"),      // items/deadpool_katana.json -> deadpool/katana
        SHOTGUN("Shotgun", 0xB0B0B0, "deadpool_shotgun"),     // items/deadpool_shotgun.json -> punishgers/shotgun
        GRENADE("Grenade", 0x7FB24A, "deadpool_grenade"),     // items/deadpool_grenade.json -> skullfire/grenade
        BANANA("Banana Peel", 0xFFE135, "deadpool_bananapeel"), // items/deadpool_bananapeel.json -> deadpool/bananapeel
        CAKE("Cake", 0xF6B8CF, "deadpool_cake"),                // -> cakemonster/cake
        ROCKET("Rocket Launcher", 0xE0702A, "deadpool_rocketlauncher"), // -> cluck/grenade_launcher
        KNIVES("Throwing Knives", 0xC8C8D0, "deadpool_knife"),  // -> deadpool/knife (the boss mode knife)
        HOOK("Grappling Hook", 0x9A9A9A, "tripwire_hook"),
        SHIELD("Shield", 0x3F6FD8, "deadpool_shield"),          // -> sgt/shield
        BARREL("Powder Keg", 0xB5651D, "deadpool_keg"),         // -> Gravy Jones' keg
        ARM("Arm Rocket", 0xB0161E, "deadpool_arm"),            // -> deadpool/fist, a red fist
        EXTINGUISHER("Fire Extinguisher", 0xE8E8F0, "powder_snow_bucket"),
        JETPACK("Jetpack", 0xFF8A2A, "firework_rocket");

        final String display;
        final TextColor color;
        final String look; // the item definition (items/<look>.json) the card borrows its model from

        Item(String display, int rgb, String look) {
            this.display = display;
            this.color = TextColor.color(rgb);
            this.look = look;
        }
    }

    private final Map<Item, Double> weights = new EnumMap<>(Item.class);
    private final boolean noRepeats;
    private final List<Item> cycle = new ArrayList<>(); // empty: roll by weight instead
    private int cycleIndex;
    private final SoundEffect pullSound, useSound;

    private final KatanaPop katana;
    private final Projectile grenade;
    private final BagCake cake;
    private final BagRocket rocket;
    private final DioKnives knives;
    private final Parry parry;

    // Grappling hook
    private final double hookRange, hookPullSpeed, hookYank, hookYankLift, hookDamage;
    private final int hookMaxTicks;
    private final SoundEffect hookSound, hookHitSound;
    private @Nullable Location hookAnchor;
    private @Nullable ItemDisplay hookDisplay;
    private int hookTicks;

    // Shield: how long Sgt's shield shows in his off hand
    private final int shieldShowTicks;
    private int shieldLeft;

    // Powder keg
    private final double kegThrowSpeed, kegGravity, kegHitRadius, kegRadius, kegDamage, kegKnockback, kegSelfLaunch;
    private final double kegBottom, kegHeight, kegWidth; // model measurements at scale 1
    private final int kegTicks, maxKegs, kegHp, kegShotgunDamage;
    private final float kegScale;
    private final SoundEffect kegThrowSound, kegBlastSound, kegHitSound;
    private final List<Keg> kegs = new ArrayList<>();

    // Arm rocket
    static final Particle.DustOptions BLOOD = new Particle.DustOptions(Color.fromRGB(150, 8, 12), 1.4f);
    static final Particle.DustOptions BLOOD_DARK = new Particle.DustOptions(Color.fromRGB(95, 4, 8), 1.8f);
    private final ArmStats armStats;
    private final double puddleRadius;
    private final int puddleTicks, puddleSlowness, oneArmTicks;
    private final SoundEffect armCutSound, armLaunchSound, armSplatSound, armQuipSound;
    private final double armQuipChance;
    private final List<ArmRocket> arms = new ArrayList<>();
    private final List<Puddle> puddles = new ArrayList<>();

    // Fire extinguisher
    private final int sprayTicks, sprayPushInterval;
    private final double sprayRange, sprayCone, sprayPush, sprayThrust, sprayMaxSpeed;
    private final SoundEffect spraySound;
    private int sprayLeft;

    // Jetpack
    private final int jetTicks, sputterTicks;
    private final double jetSpeed, jetLift, sputterChance;
    private final SoundEffect jetSound, sputterSound;
    private int jetLeft, sputterLeft;

    private final double eatSeconds, heal, speedMultiplier;
    private final int speedTicks;
    private final boolean interruptOnHit;
    private final SoundEffect eatenSound, putAwaySound, takeOutSound;

    private final double shotgunRange, shotgunCone, shotgunSpreadDeg, damageNear, damageFar, knockbackNear, knockbackFar, recoil;
    private final int pellets;
    private final SoundEffect shotgunSound;

    private final double peelThrowSpeed, peelGravity, peelTrigger, slipDamage, slipLift, slipPush, slipStunSeconds;
    private final int peelTicks, maxPeels;
    private final float peelScale;
    private final SoundEffect peelThrowSound, peelLandSound, slipSound;
    private final List<Peel> peels = new ArrayList<>();
    private StatusEffects.Spec slipSpec; // built on first use (templates.yml is loaded by then)

    private Item next;             // always rolled: what comes out of the bag next
    private boolean foodOut;       // the chimichanga is in his hand
    private @Nullable ItemStack savedHand;
    private int botEatLeft, speedLeft, age;

    public BagOfTricks(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        ConfigurationSection w = Configs.requireSection(this.config, "weights");
        for (Item item : Item.values()) weights.put(item, Math.max(0, w.getDouble(item.name().toLowerCase(), 1.0)));
        this.noRepeats = Configs.requireBoolean(this.config, "no_repeats");
        for (String name : this.config.getStringList("cycle")) {
            try {
                cycle.add(Item.valueOf(name.trim().toUpperCase()));
            } catch (IllegalArgumentException e) {
                throw new IllegalStateException("bag cycle: there's no item called '" + name + "'");
            }
        }
        this.pullSound = SoundEffect.optional(this.config, "visuals.pull_sound");
        this.useSound = SoundEffect.optional(this.config, "visuals.use_sound");

        this.katana = new KatanaPop(withType(Configs.requireSection(this.config, "katana")), skin);
        this.grenade = new Projectile(withType(Configs.requireSection(this.config, "grenade")), skin);
        this.cake = new BagCake(withType(Configs.requireSection(this.config, "cake")), skin);
        this.rocket = new BagRocket(withType(Configs.requireSection(this.config, "rocket")), skin);
        this.knives = new DioKnives(withType(Configs.requireSection(this.config, "knives")), skin);
        ConfigurationSection sh = Configs.requireSection(this.config, "shield");
        this.parry = new Parry(withType(sh), skin);
        this.shieldShowTicks = (int) Math.round(Configs.requireDouble(sh, "show_time") * 20);

        ConfigurationSection hk = Configs.requireSection(this.config, "hook");
        this.hookRange = Configs.requireDouble(hk, "range");
        this.hookPullSpeed = Configs.requireDouble(hk, "pull_speed");
        this.hookMaxTicks = (int) Math.round(Configs.requireDouble(hk, "max_pull_time") * 20);
        this.hookYank = Configs.requireDouble(hk, "yank");
        this.hookYankLift = Configs.requireDouble(hk, "yank_lift");
        this.hookDamage = Configs.requireDouble(hk, "damage");
        this.hookSound = SoundEffect.optional(hk, "sound");
        this.hookHitSound = SoundEffect.optional(hk, "hit_sound");

        ConfigurationSection kg = Configs.requireSection(this.config, "barrel");
        this.kegThrowSpeed = Configs.requireDouble(kg, "throw_speed");
        this.kegGravity = Configs.requireDouble(kg, "gravity");
        this.kegTicks = (int) Math.round(Configs.requireDouble(kg, "duration") * 20);
        this.kegHitRadius = Configs.requireDouble(kg, "hit_radius");
        this.kegRadius = Configs.requireDouble(kg, "explosion_radius");
        this.kegDamage = Configs.requireDouble(kg, "damage");
        this.kegKnockback = Configs.requireDouble(kg, "knockback");
        this.kegSelfLaunch = Configs.requireDouble(kg, "self_launch");
        this.maxKegs = Math.max(1, Configs.requireInt(kg, "max_kegs"));
        this.kegScale = (float) Configs.requireDouble(kg, "scale");
        this.kegHp = Math.max(1, Configs.requireInt(kg, "hp"));
        this.kegShotgunDamage = Math.max(1, Configs.requireInt(kg, "shotgun_damage"));
        this.kegBottom = Configs.requireDouble(kg, "model_bottom");
        this.kegHeight = Configs.requireDouble(kg, "model_height");
        this.kegWidth = Configs.requireDouble(kg, "model_width");
        this.kegThrowSound = SoundEffect.optional(kg, "throw_sound");
        this.kegBlastSound = SoundEffect.optional(kg, "blast_sound");
        this.kegHitSound = SoundEffect.optional(kg, "hit_sound");

        ConfigurationSection ar = Configs.requireSection(this.config, "arm");
        this.armStats = ArmStats.parse(ar);
        this.puddleRadius = Configs.requireDouble(ar, "puddle_radius");
        this.puddleTicks = (int) Math.round(Configs.requireDouble(ar, "puddle_time") * 20);
        this.puddleSlowness = Math.max(0, Configs.requireInt(ar, "puddle_slowness"));
        this.oneArmTicks = (int) Math.round(Configs.requireDouble(ar, "one_arm_time") * 20);
        this.armCutSound = SoundEffect.optional(ar, "cut_sound");
        this.armLaunchSound = SoundEffect.optional(ar, "launch_sound");
        this.armSplatSound = SoundEffect.optional(ar, "splat_sound");
        this.armQuipSound = SoundEffect.optional(ar, "quip_sound");
        this.armQuipChance = Configs.requireDouble(ar, "quip_chance");

        ConfigurationSection ex = Configs.requireSection(this.config, "extinguisher");
        this.sprayTicks = (int) Math.round(Configs.requireDouble(ex, "duration") * 20);
        this.sprayRange = Configs.requireDouble(ex, "range");
        this.sprayCone = Configs.requireDouble(ex, "cone_radius");
        this.sprayPush = Configs.requireDouble(ex, "push");
        this.sprayPushInterval = Math.max(1, Configs.requireInt(ex, "push_interval"));
        this.sprayThrust = Configs.requireDouble(ex, "thrust");
        this.sprayMaxSpeed = Configs.requireDouble(ex, "max_speed");
        this.spraySound = SoundEffect.optional(ex, "sound");

        ConfigurationSection jp = Configs.requireSection(this.config, "jetpack");
        this.jetTicks = (int) Math.round(Configs.requireDouble(jp, "duration") * 20);
        this.jetSpeed = Configs.requireDouble(jp, "speed");
        this.jetLift = Configs.requireDouble(jp, "lift");
        this.sputterChance = Configs.requireDouble(jp, "sputter_chance");
        this.sputterTicks = Math.max(1, (int) Math.round(Configs.requireDouble(jp, "sputter_time") * 20));
        this.jetSound = SoundEffect.optional(jp, "sound");
        this.sputterSound = SoundEffect.optional(jp, "sputter_sound");

        ConfigurationSection f = Configs.requireSection(this.config, "chimichanga");
        this.eatSeconds = Configs.requireDouble(f, "eat_time");
        this.heal = Configs.requireDouble(f, "heal");
        this.speedMultiplier = Configs.requireDouble(f, "speed_multiplier");
        this.speedTicks = (int) Math.round(Configs.requireDouble(f, "speed_time") * 20);
        this.interruptOnHit = Configs.requireBoolean(f, "interrupt_on_hit");
        this.eatenSound = SoundEffect.optional(f, "eaten_sound");
        this.putAwaySound = SoundEffect.optional(f, "put_away_sound");
        this.takeOutSound = SoundEffect.optional(f, "take_out_sound");

        ConfigurationSection s = Configs.requireSection(this.config, "shotgun");
        this.shotgunRange = Configs.requireDouble(s, "range");
        this.shotgunCone = Configs.requireDouble(s, "cone_radius");
        this.shotgunSpreadDeg = Configs.requireDouble(s, "spread_deg");
        this.damageNear = Configs.requireDouble(s, "damage_near");
        this.damageFar = Configs.requireDouble(s, "damage_far");
        this.knockbackNear = Configs.requireDouble(s, "knockback_near");
        this.knockbackFar = Configs.requireDouble(s, "knockback_far");
        this.recoil = Configs.requireDouble(s, "recoil");
        this.pellets = Configs.requireInt(s, "pellets");
        this.shotgunSound = SoundEffect.optional(s, "sound");

        ConfigurationSection b = Configs.requireSection(this.config, "banana");
        this.peelThrowSpeed = Configs.requireDouble(b, "throw_speed");
        this.peelGravity = Configs.requireDouble(b, "gravity");
        this.peelTicks = (int) Math.round(Configs.requireDouble(b, "duration") * 20);
        this.peelTrigger = Configs.requireDouble(b, "trigger_radius");
        this.slipDamage = Configs.requireDouble(b, "slip_damage");
        this.slipLift = Configs.requireDouble(b, "slip_lift");
        this.slipPush = Configs.requireDouble(b, "slip_push");
        this.slipStunSeconds = Configs.requireDouble(b, "slip_stun");
        this.maxPeels = Math.max(1, Configs.requireInt(b, "max_peels"));
        this.peelScale = (float) Configs.requireDouble(b, "scale");
        this.peelThrowSound = SoundEffect.optional(b, "throw_sound");
        this.peelLandSound = SoundEffect.optional(b, "land_sound");
        this.slipSound = SoundEffect.optional(b, "slip_sound");
        this.next = cycle.isEmpty() ? roll(null) : cycle.get(0);
    }

    /** What's in the bag right now - the secondary uses it, and it picks the ult. */
    Item next() {
        return next;
    }

    /** With a cycle: the item after the current one (the card shows it). Null when items are rolled. */
    @Nullable Item upNext() {
        return cycle.isEmpty() ? null : cycle.get((cycleIndex + 1) % cycle.size());
    }

    /** On to the next thing: the next item in the cycle, or a fresh roll. */
    private void step() {
        if (cycle.isEmpty()) {
            next = roll(next);
            return;
        }
        cycleIndex = (cycleIndex + 1) % cycle.size();
        next = cycle.get(cycleIndex);
    }

    /** The ult used up what was in the bag: on to the next thing (the bag's own cooldown isn't touched). */
    void advance(Hero hero) {
        if (foodOut) restoreHand(hero); // the chimichanga in his hand went into the ult
        step();
        announce(hero);
    }

    /** A copy of {@code src} as a slot ability (its own type), for the moves built inside the bag. */
    private static MemoryConfiguration withType(ConfigurationSection src) {
        MemoryConfiguration c = new MemoryConfiguration();
        for (String k : src.getKeys(true)) {
            Object v = src.get(k);
            if (!(v instanceof ConfigurationSection)) c.set(k, v);
        }
        c.set("type", "SECONDARY");
        return c;
    }

    /** True while the chimichanga is in his hand (the deagles are put away). */
    public boolean isFoodOut() {
        return foodOut;
    }

    static boolean isChimichanga(@Nullable ItemStack item) {
        return item != null && item.hasItemMeta()
                && item.getItemMeta().getPersistentDataContainer().has(FOOD_TAG, PersistentDataType.BYTE);
    }

    // ------------------------------------------------------------------ pulling and using

    /** A random item by weight - never {@code exclude} with {@code no_repeats}. */
    private Item roll(@Nullable Item exclude) {
        double total = 0;
        for (Item item : Item.values()) if (!(noRepeats && item == exclude)) total += weights.get(item);
        if (total <= 0) return Item.values()[ThreadLocalRandom.current().nextInt(Item.values().length)];
        double r = ThreadLocalRandom.current().nextDouble(total);
        for (Item item : Item.values()) {
            if (noRepeats && item == exclude) continue;
            r -= weights.get(item);
            if (r < 0) return item;
        }
        return Item.KATANA;
    }

    /** Press: use what's next in the bag. */
    @Override
    public void perform(Hero hero) {
        Controller c = hero.getController();
        switch (next) {
            case CHIMICHANGA -> {
                takeOutFood(hero, c); // the cooldown waits until it's eaten
                return;
            }
            case KATANA -> {
                if (!katana.execute(hero)) {
                    resolveMissCooldown(); // didn't go: nothing spent
                    return;
                }
            }
            case SHOTGUN -> shotgun(hero, c);
            case GRENADE -> {
                if (!grenade.execute(hero)) {
                    resolveMissCooldown();
                    return;
                }
            }
            case BANANA -> throwPeel(hero, c);
            case CAKE -> {
                if (!cake.execute(hero)) {
                    resolveMissCooldown();
                    return;
                }
            }
            case ROCKET -> {
                if (!rocket.execute(hero)) {
                    resolveMissCooldown();
                    return;
                }
            }
            case KNIVES -> {
                if (!knives.execute(hero)) {
                    resolveMissCooldown();
                    return;
                }
            }
            case HOOK -> grapple(hero, c);
            case SHIELD -> {
                if (!parry.execute(hero)) {
                    resolveMissCooldown();
                    return;
                }
                showShield(hero, c);
            }
            case BARREL -> throwKeg(hero, c);
            case ARM -> fireArm(hero, c);
            case EXTINGUISHER -> sprayLeft = sprayTicks;
            case JETPACK -> {
                jetLeft = jetTicks;
                sputterLeft = 0;
            }
        }
        useSound.play(c.getLocation(), c);
        used(hero);
    }

    /** The cake landed: the bag's ready again, right now (the next thing's already rolled). */
    void cakeLanded(Hero hero) {
        if (!getCooldownObject().isInUse()) return;
        getCooldownObject().reset();
        Controller c = hero.getController();
        if (c != null) {
            c.sendActionBar(Component.text("Cake landed - the bag's ready! ", Item.CAKE.color)
                    .append(Component.text("(" + next.display + ")", next.color)));
            pullSound.play(c.getLocation(), c);
        }
        paint(hero);
    }

    /** A head can't reach into a bag. */
    @Override
    protected boolean canUse(Hero hero) {
        return !NotDeadYet.of(hero).map(NotDeadYet::isHeadless).orElse(false);
    }

    /**
     * With Maximum Effort's katanas out the secondary throws one (the bag waits, its cooldown untouched); with the
     * chimichanga out it puts it back (uneaten - it's still next).
     */
    @Override
    protected boolean canRecast(Hero hero) {
        return katanasOut(hero) || foodOut;
    }

    @Override
    protected boolean tryRecast(Hero hero) {
        if (katanasOut(hero)) return hero.findAbility(DeadpoolUlt.class).map(u -> u.katanaThrow(hero)).orElse(false);
        putAway(hero);
        return true;
    }

    private static boolean katanasOut(Hero hero) {
        return hero.findAbility(DeadpoolUlt.class).map(DeadpoolUlt::katanasOut).orElse(false);
    }

    /** Used up: the cooldown starts and the bag moves on. */
    private void used(Hero hero) {
        resolveCooldown(hero);
        step();
        announce(hero);
    }

    private void announce(Hero hero) {
        Controller c = hero.getController();
        if (c != null) {
            pullSound.play(c.getLocation(), c);
            c.sendActionBar(Component.text("Next out of the bag: ", NamedTextColor.GRAY)
                    .append(Component.text(next.display.toUpperCase(), next.color).decorate(TextDecoration.BOLD)));
        }
        paint(hero);
    }

    // ------------------------------------------------------------------ the chimichanga

    private ItemStack chimichanga() {
        ItemStack food = ItemBuilder.from(Material.BREAD)
                .name(Component.text("Chimichanga", Item.CHIMICHANGA.color).decoration(TextDecoration.ITALIC, false))
                .build();
        food.setData(DataComponentTypes.FOOD, FoodProperties.food().nutrition(0).saturation(0f).canAlwaysEat(true).build());
        food.setData(DataComponentTypes.CONSUMABLE, Consumable.consumable()
                .consumeSeconds((float) eatSeconds)
                .animation(ItemUseAnimation.EAT)
                .build());
        food.editMeta(m -> m.getPersistentDataContainer().set(FOOD_TAG, PersistentDataType.BYTE, (byte) 1));
        return food;
    }

    private void takeOutFood(Hero hero, Controller c) {
        ItemStack hand = c.getInventoryItem(CosmeticManager.SLOT_PRIMARY);
        savedHand = hand != null && !hand.getType().isAir() && !isChimichanga(hand) ? hand.clone() : savedHand;
        c.setInventoryItem(CosmeticManager.SLOT_PRIMARY, chimichanga());
        foodOut = true;
        takeOutSound.play(c.getLocation(), c);
        botEatLeft = c.isPlayer() ? 0 : (int) Math.round(eatSeconds * 20); // bots can't hold right-click: they just chew
        c.sendActionBar(Component.text("Chimichanga out - hold right-click to eat it", Item.CHIMICHANGA.color));
    }

    /** Back in the bag, uneaten (still yours to use later). */
    private void putAway(Hero hero) {
        Controller c = hero.getController();
        restoreHand(hero);
        if (c != null) putAwaySound.play(c.getLocation(), c);
    }

    private void restoreHand(Hero hero) {
        foodOut = false;
        botEatLeft = 0;
        Controller c = hero.getController();
        if (c != null) {
            ItemStack hand = c.getInventoryItem(CosmeticManager.SLOT_PRIMARY);
            if ((hand == null || hand.getType().isAir() || isChimichanga(hand)) && savedHand != null) {
                c.setInventoryItem(CosmeticManager.SLOT_PRIMARY, savedHand);
            }
        }
        savedHand = null;
        hero.findAbility(TwinDeagles.class).ifPresent(TwinDeagles::resync);
    }

    /** He finished eating it (from DeadpoolListener, or a bot's chewing ran out). */
    void ateChimichanga(Hero hero) {
        if (!foodOut) return;
        Controller c = hero.getController();
        LivingEntity self = c != null ? c.getEntity() : null;
        restoreHand(hero);
        if (self == null) return;
        AttributeInstance max = self.getAttribute(Attribute.MAX_HEALTH);
        double cap = max != null ? max.getValue() : self.getHealth();
        if (!self.isDead()) self.setHealth(Math.min(cap, self.getHealth() + heal));
        hero.getAttributes().addSpeedMultiplier(c, SPEED_KEY, speedMultiplier);
        speedLeft = speedTicks;
        Location at = self.getLocation().add(0, 1.2, 0);
        eatenSound.play(at, c);
        self.getWorld().spawnParticle(Particle.HEART, at.clone().add(0, 0.8, 0), 3, 0.3, 0.2, 0.3, 0);
        self.getWorld().spawnParticle(Particle.ITEM, at, 12, 0.2, 0.2, 0.2, 0.05, new ItemStack(Material.BREAD));
        c.sendActionBar(Component.text("Delicious. +" + (int) heal + " HP, and you're FAST", Item.CHIMICHANGA.color));
        used(hero);
    }

    /** Getting hit mid-chew makes him stop chewing. */
    /** The shield's parry hears about hits through us (it isn't one of the hero's own abilities). */
    @Override
    public void onKnockbackTaken(Hero hero, Entity source, Vector knockback) {
        parry.onKnockbackTaken(hero, source, knockback);
    }

    @Override
    public void onAbilityUse(Hero hero, me.stolyy.heroes.ability.Ability ability) {
        super.onAbilityUse(hero, ability);
        parry.onAbilityUse(hero, ability);
    }

    @Override
    public void onDamageTaken(Hero hero, Entity source, double amount) {
        parry.onDamageTaken(hero, source, amount);
        if (!foodOut || !interruptOnHit || amount <= 0) return;
        Controller c = hero.getController();
        if (c == null) return;
        if (c.getEntity() instanceof Player p && p.hasActiveItem() && isChimichanga(p.getActiveItem())) {
            p.clearActiveItem();
            c.sendActionBar(Component.text("Can't eat while getting shot!", NamedTextColor.RED));
        }
        if (botEatLeft > 0) botEatLeft = (int) Math.round(eatSeconds * 20); // bots start chewing over
    }

    // ------------------------------------------------------------------ the shotgun

    private void shotgun(Hero hero, Controller c) {
        LivingEntity self = c.getEntity();
        Location eye = c.getEyeLocation();
        Vector dir = eye.getDirection().normalize();
        World world = eye.getWorld();
        for (LivingEntity victim : Hitbox.cone(eye, dir, shotgunCone, shotgunRange)
                .exclude(self).excludeTeammates(self).checkWalls(true).get()) {
            Location center = victim.getLocation().add(0, victim.getHeight() * 0.5, 0);
            double t = Math.min(1.0, center.distance(eye) / shotgunRange);
            hit(hero, victim)
                    .damage(damageNear + (damageFar - damageNear) * t)
                    .knockback(knockbackNear + (knockbackFar - knockbackNear) * t)
                    .direction(dir)
                    .execute();
            world.spawnParticle(Particle.CRIT, center, 14, 0.25, 0.35, 0.25, 0.3);
            world.spawnParticle(Particle.DAMAGE_INDICATOR, center, 4, 0.2, 0.3, 0.2, 0.1);
        }
        // The pellets, for show.
        for (int i = 0; i < pellets; i++) {
            Vector p = VectorUtil.randomSpread(dir, shotgunSpreadDeg).normalize();
            RayTraceResult wall = world.rayTraceBlocks(eye, p, shotgunRange, FluidCollisionMode.NEVER, true);
            double len = wall != null ? wall.getHitPosition().distance(eye.toVector()) : shotgunRange;
            for (double d = 0.8; d < len; d += 0.5) {
                world.spawnParticle(Particle.SMOKE, eye.clone().add(p.clone().multiply(d)), 1, 0, 0, 0, 0);
            }
            if (wall != null) world.spawnParticle(Particle.CRIT, wall.getHitPosition().toLocation(world), 2, 0.05, 0.05, 0.05, 0.1);
        }
        // Kegs in the blast go off too.
        for (Keg keg : new ArrayList<>(kegs)) {
            if (!keg.landed || !keg.world.equals(world)) continue;
            Vector to = keg.center().subtract(eye.toVector());
            double along = to.dot(dir);
            if (along > 0 && along <= shotgunRange && to.clone().subtract(dir.clone().multiply(along)).length() <= shotgunCone + keg.radius()) {
                damageKeg(hero, keg, kegShotgunDamage, keg.center());
            }
        }
        Location muzzle = eye.clone().add(dir.clone().multiply(1.0));
        world.spawnParticle(Particle.FLASH, muzzle, 1, 0, 0, 0, 0, Color.WHITE);
        world.spawnParticle(Particle.LARGE_SMOKE, muzzle, 6, 0.15, 0.15, 0.15, 0.03);
        shotgunSound.play(eye, c);
        // It kicks him back the other way - aim down and it's a rocket jump.
        Vector kick = dir.clone().multiply(-recoil);
        kick.setY(Math.max(kick.getY(), 0.2));
        c.setVelocity(kick);
        c.swingMainHand();
    }

    // ------------------------------------------------------------------ the banana peel

    private void throwPeel(Hero hero, Controller c) {
        Location eye = c.getEyeLocation();
        Vector dir = eye.getDirection().normalize();
        if (peels.size() >= maxPeels) peels.remove(0).remove(); // the oldest goes
        peels.add(new Peel(eye.clone().add(dir.clone().multiply(0.8)).subtract(0, 0.3, 0), dir.multiply(peelThrowSpeed).add(new Vector(0, 0.15, 0))));
        peelThrowSound.play(eye, c);
        c.swingMainHand();
    }

    private static ItemStack peelItem() {
        ItemStack item = new ItemStack(Material.STICK);
        item.setData(DataComponentTypes.ITEM_MODEL, Key.key("minecraft", Item.BANANA.look));
        return item;
    }

    /** Feet out from under them. */
    private void slip(Hero hero, LivingEntity self, LivingEntity victim, Location at) {
        if (!GameManager.canTarget(self, victim) || SpawnProtection.isProtected(victim)) return;
        hit(hero, victim).damage(slipDamage).knockback(0).execute();
        if (!StatusEffects.isHeld(victim)) {
            Vector forward = victim.getLocation().getDirection().setY(0);
            if (forward.lengthSquared() < 1.0E-6) forward = new Vector(0, 0, 1);
            Interactions.applyVelocity(victim, forward.normalize().multiply(slipPush).setY(slipLift));
        }
        if (slipSpec == null) slipSpec = KitStatus.timed("stun", slipStunSeconds);
        StatusEffects.applyTo(victim, slipSpec, new Object(), null, null);
        slipSound.play(at);
        at.getWorld().spawnParticle(Particle.ITEM, at.clone().add(0, 0.3, 0), 16, 0.3, 0.2, 0.3, 0.1, peelItem());
        at.getWorld().spawnParticle(Particle.CLOUD, at.clone().add(0, 0.2, 0), 8, 0.3, 0.05, 0.3, 0.03);
        Hero vh = HeroManager.getHero(victim);
        if (vh != null && vh.getController() != null) {
            vh.getController().sendActionBar(Component.text("You slipped on a banana peel.", Item.BANANA.color));
        }
    }

    /** A peel: flies in an arc, then lies where it lands until someone steps on it. */
    private final class Peel {
        private final World world;
        private final ItemDisplay display;
        private Vector pos, vel;
        private boolean landed;
        private int age;

        Peel(Location from, Vector velocity) {
            this.world = from.getWorld();
            this.pos = from.toVector();
            this.vel = velocity;
            this.display = ItemDisplayBuilder.create(AbstractDisplayBuilder.canonical(from))
                    .item(peelItem())
                    .transformType(ItemDisplay.ItemDisplayTransform.NONE)
                    .scale(peelScale)
                    .smooth(1, 1)
                    .spawn();
            float yaw = (float) ThreadLocalRandom.current().nextDouble(360);
            Quaternionf rot = AbstractDisplayBuilder.yawRotation(yaw);
            AbstractDisplayBuilder.edit(display, t -> new Transformation(t.getTranslation(), rot, t.getScale(), t.getRightRotation()));
        }

        /** True when it's gone. */
        boolean tick(Hero hero) {
            age++;
            if (!display.isValid()) return true;
            if (!landed) {
                vel.setY(vel.getY() - peelGravity);
                double len = vel.length();
                RayTraceResult hit = len > 1.0E-4
                        ? world.rayTraceBlocks(pos.toLocation(world), vel.clone().multiply(1 / len), len + 0.05, FluidCollisionMode.NEVER, true)
                        : null;
                if (hit != null && hit.getHitBlockFace() == BlockFace.UP) {
                    pos = hit.getHitPosition().clone().add(new Vector(0, 0.01, 0));
                    landed = true;
                    age = 0;
                    peelLandSound.play(pos.toLocation(world));
                } else if (hit != null) { // hit a wall: drop down it
                    pos = hit.getHitPosition().clone().add(hit.getHitBlockFace().getDirection().multiply(0.15));
                    vel = new Vector(0, Math.min(0, vel.getY()), 0);
                } else {
                    pos.add(vel);
                }
                if (pos.getY() < world.getMinHeight()) {
                    remove();
                    return true;
                }
            } else {
                if (age > peelTicks) {
                    world.spawnParticle(Particle.POOF, pos.toLocation(world).add(0, 0.2, 0), 5, 0.15, 0.1, 0.15, 0.02);
                    remove();
                    return true;
                }
                Controller c = hero.getController();
                LivingEntity self = c != null ? c.getEntity() : null;
                if (self != null) {
                    Location at = pos.toLocation(world);
                    for (LivingEntity victim : Hitbox.sphere(at.clone().add(0, 0.3, 0), peelTrigger)
                            .exclude(self).excludeTeammates(self).get()) {
                        if (Math.abs(victim.getLocation().getY() - pos.getY()) > 0.7) continue; // has to step on it
                        slip(hero, self, victim, at);
                        remove();
                        return true;
                    }
                }
            }
            display.teleport(AbstractDisplayBuilder.canonical(pos.toLocation(world).add(0, peelScale * 0.5, 0)));
            return false;
        }

        void remove() {
            if (display.isValid()) display.remove();
        }
    }

    // ------------------------------------------------------------------ the grappling hook

    private void grapple(Hero hero, Controller c) {
        LivingEntity self = c.getEntity();
        Location eye = c.getEyeLocation();
        Vector dir = eye.getDirection().normalize();
        World world = eye.getWorld();
        var enemies = me.stolyy.heroes.physics.Targeting.enemies(self, true);
        RayTraceResult hit = world.rayTrace(eye, dir, hookRange, FluidCollisionMode.NEVER, true, 0.35,
                e -> e instanceof LivingEntity le && enemies.contains(le));
        hookSound.play(eye, c);
        c.swingMainHand();
        Location end = hit != null ? hit.getHitPosition().toLocation(world) : eye.clone().add(dir.clone().multiply(hookRange));
        chain(eye.clone().subtract(0, 0.3, 0), end);
        if (hit == null) return; // nothing to hook
        if (hit.getHitEntity() instanceof LivingEntity victim) {
            // Hooked someone: yank them over.
            hookHitSound.play(victim.getLocation(), c);
            if (!GameManager.canTarget(self, victim) || SpawnProtection.isProtected(victim)) return;
            hit(hero, victim).damage(hookDamage).knockback(0).execute();
            if (StatusEffects.isHeld(victim)) return;
            Vector toMe = self.getLocation().toVector().subtract(victim.getLocation().toVector());
            double d = toMe.length();
            if (d > 1.0E-3) {
                Vector yank = toMe.normalize().multiply(Math.min(hookYank, 0.35 + d * 0.12)).setY(hookYankLift);
                Interactions.applyVelocity(victim, yank);
            }
            return;
        }
        // Hooked a wall: reel himself in.
        hookAnchor = end;
        hookTicks = 0;
        removeHookDisplay();
        hookDisplay = ItemDisplayBuilder.create(AbstractDisplayBuilder.canonical(end))
                .item(new ItemStack(Material.TRIPWIRE_HOOK))
                .scale(0.8f)
                .spawn();
        hookHitSound.play(end, c);
    }

    private void tickHook(Hero hero) {
        if (hookAnchor == null) return;
        Controller c = hero.getController();
        if (c == null || c.getEntity() == null || hero.isRespawning() || ++hookTicks > hookMaxTicks) {
            endHook();
            return;
        }
        chain(c.getEyeLocation().subtract(0, 0.3, 0), hookAnchor);
        if (Pull.toward(c, hookAnchor, hookPullSpeed, 1.5, new Vector())) endHook(); // arrived
        else c.setFallDistance(0);
    }

    private void endHook() {
        hookAnchor = null;
        hookTicks = 0;
        removeHookDisplay();
    }

    private void removeHookDisplay() {
        if (hookDisplay != null && hookDisplay.isValid()) hookDisplay.remove();
        hookDisplay = null;
    }

    /** A chain of links between two points. */
    private static void chain(Location from, Location to) {
        Vector span = to.toVector().subtract(from.toVector());
        double len = span.length();
        if (len < 1.0E-3) return;
        Vector step = span.multiply(1 / len);
        Particle.DustOptions link = new Particle.DustOptions(Color.fromRGB(90, 90, 95), 0.7f);
        for (double d = 0.6; d < len; d += 0.4) {
            from.getWorld().spawnParticle(Particle.DUST, from.clone().add(step.clone().multiply(d)), 1, 0, 0, 0, 0, link);
        }
    }

    // ------------------------------------------------------------------ the shield

    /** Sgt's shield goes up in his off hand while the parry's window is open. */
    private void showShield(Hero hero, Controller c) {
        if (c.getEntity() == null || c.getEntity().getEquipment() == null) return;
        c.getEntity().getEquipment().setItemInOffHand(ItemBuilder.from(Material.STICK)
                .name(Component.text("Shield"))
                .modelData("sgt", "item", "default")
                .build());
        shieldLeft = shieldShowTicks;
    }

    private void tickShield(Hero hero) {
        if (shieldLeft <= 0 || --shieldLeft > 0) return;
        hero.findAbility(TwinDeagles.class).ifPresent(TwinDeagles::resync); // the left deagle comes back
    }

    // ------------------------------------------------------------------ the powder keg

    private void throwKeg(Hero hero, Controller c) {
        Location eye = c.getEyeLocation();
        Vector dir = eye.getDirection().normalize();
        if (kegs.size() >= maxKegs) kegs.remove(0).remove(); // the oldest goes
        kegs.add(new Keg(eye.clone().add(dir.clone().multiply(1.2)).subtract(0, 0.8, 0),
                dir.multiply(kegThrowSpeed).add(new Vector(0, 0.2, 0)), hero.getSkin().getId()));
        kegThrowSound.play(eye, c);
        c.swingMainHand();
    }

    /** A deagle bullet went down this line: a keg it passes through loses 1 HP. */
    void shotFired(Hero hero, Location start, Vector dir, double length) {
        if (kegs.isEmpty()) return;
        Vector s = start.toVector();
        Vector d = dir.clone().normalize();
        for (Keg keg : new ArrayList<>(kegs)) {
            if (!keg.landed || !keg.world.equals(start.getWorld())) continue;
            double t = keg.hitAlong(s, d, length);
            if (t < 0) continue;
            RayTraceResult wall = start.getWorld().rayTraceBlocks(start, d, Math.max(0.1, t - 0.3), FluidCollisionMode.NEVER, true);
            if (wall != null) continue; // a wall's in the way
            damageKeg(hero, keg, 1, s.clone().add(d.clone().multiply(t)));
        }
    }

    private void damageKeg(Hero hero, Keg keg, int amount, Vector at) {
        keg.hp -= amount;
        if (keg.hp <= 0) {
            blowKeg(hero, keg);
            return;
        }
        Location loc = at.toLocation(keg.world);
        keg.world.spawnParticle(Particle.BLOCK, loc, 14, 0.2, 0.2, 0.2, Material.SPRUCE_PLANKS.createBlockData());
        keg.world.spawnParticle(Particle.FLAME, keg.top(), 4, 0.1, 0.05, 0.1, 0.02);
        kegHitSound.play(loc);
    }

    private void blowKeg(Hero hero, Keg keg) {
        kegs.remove(keg);
        keg.remove();
        Location at = keg.center().toLocation(keg.world);
        World w = keg.world;
        w.spawnParticle(Particle.EXPLOSION_EMITTER, at, 1, 0, 0, 0, 0);
        w.spawnParticle(Particle.FLAME, at, 60, kegRadius * 0.3, kegRadius * 0.2, kegRadius * 0.3, 0.15);
        w.spawnParticle(Particle.LARGE_SMOKE, at, 30, kegRadius * 0.3, kegRadius * 0.2, kegRadius * 0.3, 0.08);
        kegBlastSound.play(at);
        Controller c = hero.getController();
        LivingEntity self = c != null ? c.getEntity() : null;
        if (self == null) return;
        for (LivingEntity victim : Hitbox.sphere(at, kegRadius).exclude(self).excludeTeammates(self).get()) {
            hit(hero, victim).damage(kegDamage).knockback(kegKnockback).fromLocation(at).execute();
        }
        // Like Gravy's kegs, it launches him too (no damage) - stand on it and shoot it for a big jump.
        if (!hero.isRespawning() && self.getWorld().equals(w)) {
            Vector away = self.getLocation().add(0, self.getHeight() * 0.5, 0).toVector().subtract(at.toVector());
            double d = away.length();
            if (d <= kegRadius) {
                if (d < 1.0E-3) away = new Vector(0, 1, 0);
                Vector launch = away.normalize().multiply(kegSelfLaunch * (1.0 - 0.5 * d / kegRadius));
                launch.setY(Math.max(launch.getY(), 0) + 0.4);
                c.setVelocity(launch);
                c.setFallDistance(0);
            }
        }
    }

    /** A keg: flies in an arc, then sits where it lands until he shoots it to 0 HP (or it's left too long). */
    private final class Keg {
        private final World world;
        private final ItemDisplay display;
        private Vector pos, vel; // pos = the bottom of the barrel
        private boolean landed;
        private int age;
        private int hp = kegHp;

        Keg(Location from, Vector velocity, String skin) {
            this.world = from.getWorld();
            this.pos = from.toVector();
            this.vel = velocity;
            this.display = ItemDisplayBuilder.create(AbstractDisplayBuilder.canonical(from))
                    .modelData("gravyjones", "keg", "default")
                    .scale(kegScale)
                    .smooth(1, 1)
                    .spawn();
        }

        Vector center() {
            return pos.clone().add(new Vector(0, height() * 0.5, 0));
        }

        Location top() {
            return pos.toLocation(world).add(0, height() + 0.1, 0);
        }

        double height() {
            return kegHeight * kegScale;
        }

        double radius() {
            return kegWidth * kegScale * 0.5;
        }

        /** The display's origin sits {@code model_bottom} x scale above the barrel's bottom. */
        Location displayAt() {
            return pos.toLocation(world).add(0, kegBottom * kegScale, 0);
        }

        /**
         * How far down the bullet line it passes through this barrel (a standing cylinder, padded by
         * {@code hit_radius}), or -1 if it misses.
         */
        double hitAlong(Vector s, Vector d, double length) {
            double r = radius() + kegHitRadius;
            double dx = d.getX(), dz = d.getZ();
            double flat = dx * dx + dz * dz;
            double t;
            if (flat < 1.0E-6) { // straight up or down
                double hx = s.getX() - pos.getX(), hz = s.getZ() - pos.getZ();
                if (hx * hx + hz * hz > r * r) return -1;
                t = Math.abs(center().getY() - s.getY());
            } else {
                t = ((pos.getX() - s.getX()) * dx + (pos.getZ() - s.getZ()) * dz) / flat;
                t = Math.max(0, Math.min(length, t));
                double px = s.getX() + dx * t - pos.getX(), pz = s.getZ() + dz * t - pos.getZ();
                if (px * px + pz * pz > r * r) return -1;
            }
            if (t > length) return -1;
            double y = s.getY() + d.getY() * t;
            if (y < pos.getY() - kegHitRadius || y > pos.getY() + height() + kegHitRadius) return -1;
            return t;
        }

        /** True when it's gone. */
        boolean tick() {
            age++;
            if (!display.isValid()) return true;
            if (!landed) {
                vel.setY(vel.getY() - kegGravity);
                double len = vel.length();
                RayTraceResult hit = len > 1.0E-4
                        ? world.rayTraceBlocks(pos.toLocation(world), vel.clone().multiply(1 / len), len + 0.05, FluidCollisionMode.NEVER, true)
                        : null;
                if (hit != null && hit.getHitBlockFace() == BlockFace.UP) {
                    pos = hit.getHitPosition().clone().add(new Vector(0, 0.01, 0));
                    landed = true;
                    age = 0;
                } else if (hit != null) {
                    pos = hit.getHitPosition().clone().add(hit.getHitBlockFace().getDirection().multiply(radius() + 0.05));
                    vel = new Vector(0, Math.min(0, vel.getY()), 0);
                } else {
                    pos.add(vel);
                }
                if (pos.getY() < world.getMinHeight()) {
                    remove();
                    return true;
                }
            } else if (age > kegTicks) {
                world.spawnParticle(Particle.POOF, center().toLocation(world), 8, 0.2, 0.2, 0.2, 0.02);
                remove();
                return true;
            } else if (hp < kegHp ? age % 3 == 0 : age % 10 == 0) { // a damaged keg's fuse fizzes
                world.spawnParticle(Particle.SMOKE, top(), 1, 0.05, 0.05, 0.05, 0.01);
                if (hp < kegHp) world.spawnParticle(Particle.FLAME, top(), 1, 0.05, 0.02, 0.05, 0.01);
            }
            display.teleport(AbstractDisplayBuilder.canonical(displayAt()));
            return false;
        }

        void remove() {
            if (display.isValid()) display.remove();
        }
    }

    // ------------------------------------------------------------------ the arm rocket

    private void fireArm(Hero hero, Controller c) {
        LivingEntity self = c.getEntity();
        Location eye = c.getEyeLocation();
        Vector dir = eye.getDirection().normalize();
        World world = eye.getWorld();
        // The cut: a katana flash at his left shoulder, and a lot of blood.
        double yaw = Math.toRadians(eye.getYaw());
        Vector left = new Vector(Math.cos(yaw), 0, Math.sin(yaw)); // his left
        Location shoulder = eye.clone().subtract(0, 0.45, 0).add(left.clone().multiply(0.35));
        world.spawnParticle(Particle.SWEEP_ATTACK, shoulder, 1, 0, 0, 0, 0);
        world.spawnParticle(Particle.DUST, shoulder, 20, 0.15, 0.15, 0.15, 0, BLOOD);
        world.spawnParticle(Particle.BLOCK, shoulder, 12, 0.1, 0.1, 0.1, Material.REDSTONE_BLOCK.createBlockData());
        armCutSound.play(shoulder, c);
        armLaunchSound.play(shoulder, c);
        if (ThreadLocalRandom.current().nextDouble() < armQuipChance) armQuipSound.play(shoulder, c); // the rare line
        hero.findAbility(TwinDeagles.class).ifPresent(t -> t.loseArm(hero, oneArmTicks));
        launchArm(shoulder.add(dir.clone().multiply(0.6)), dir, armStats);
    }

    /** How a severed arm flies and hits - the bag's own, or Arm-ageddon's (its {@code arm} section). */
    record ArmStats(double speed, double gravity, double range, double hitRadius, double damage, double knockback,
                    double blastRadius, double blastDamage, double blastKnockback, double puddleChance) {
        static ArmStats parse(ConfigurationSection s) {
            return new ArmStats(
                    Configs.requireDouble(s, "speed"),
                    Configs.requireDouble(s, "gravity"),
                    Configs.requireDouble(s, "range"),
                    Configs.requireDouble(s, "radius"),
                    Configs.requireDouble(s, "damage"),
                    Configs.requireDouble(s, "knockback"),
                    Configs.requireDouble(s, "explosion_radius"),
                    Configs.requireDouble(s, "explosion_damage"),
                    Configs.requireDouble(s, "explosion_knockback"),
                    s.contains("puddle_chance") ? s.getDouble("puddle_chance") : 1.0);
        }
    }

    /** A severed arm (the red fist) flying from {@code from} along {@code dir}. Puddles land where the bag's do. */
    void launchArm(Location from, Vector dir, ArmStats stats) {
        ItemStack fist = new ItemStack(Material.STICK); // items/deadpool_arm.json: a red fist
        fist.setData(DataComponentTypes.ITEM_MODEL, Key.key("minecraft", Item.ARM.look));
        arms.add(new ArmRocket(from, dir.clone().normalize().multiply(stats.speed()), fist, stats));
    }

    /** His arm (a red fist), flying like a rocket with a trail of blood. */
    private final class ArmRocket {
        private final World world;
        private final ItemDisplay display;
        private final ArmStats stats;
        private Vector pos, vel;
        private double travelled;

        ArmRocket(Location from, Vector velocity, ItemStack gun, ArmStats stats) {
            this.world = from.getWorld();
            this.pos = from.toVector();
            this.vel = velocity;
            this.stats = stats;
            this.display = ItemDisplayBuilder.create(AbstractDisplayBuilder.canonical(from))
                    .item(gun)
                    .scale(1.1f)
                    .smooth(1, 1)
                    .spawn();
            AbstractDisplayBuilder.orient(display, velocity);
        }

        /** True when it's gone. */
        boolean tick(Hero hero) {
            if (!display.isValid()) return true;
            Controller c = hero.getController();
            LivingEntity self = c != null ? c.getEntity() : null;
            vel.setY(vel.getY() - stats.gravity());
            double len = vel.length();
            Location at = pos.toLocation(world);
            // An enemy in the way?
            if (self != null) {
                for (LivingEntity victim : Hitbox.sphere(at, stats.hitRadius()).exclude(self).excludeTeammates(self).get()) {
                    hit(hero, victim).damage(stats.damage()).knockback(stats.knockback()).direction(vel.clone().normalize()).execute();
                    burst(hero, at, victim);
                    return true;
                }
            }
            RayTraceResult wall = len > 1.0E-4
                    ? world.rayTraceBlocks(at, vel.clone().multiply(1 / len), len, FluidCollisionMode.NEVER, true)
                    : null;
            if (wall != null) {
                burst(hero, wall.getHitPosition().toLocation(world), null);
                return true;
            }
            pos.add(vel);
            travelled += len;
            if (travelled > stats.range() || pos.getY() < world.getMinHeight()) {
                burst(hero, pos.toLocation(world), null);
                return true;
            }
            Location now = pos.toLocation(world);
            display.teleport(AbstractDisplayBuilder.canonical(now));
            AbstractDisplayBuilder.orient(display, vel);
            world.spawnParticle(Particle.DUST, now, 3, 0.08, 0.08, 0.08, 0, BLOOD);
            world.spawnParticle(Particle.DUST, now, 1, 0.05, 0.05, 0.05, 0, BLOOD_DARK);
            world.spawnParticle(Particle.FALLING_DRIPSTONE_LAVA, now, 1, 0.05, 0.05, 0.05, 0);
            return false;
        }

        /** It bursts: a splash of damage, and a puddle of blood on the floor below. */
        private void burst(Hero hero, Location at, @Nullable LivingEntity direct) {
            remove();
            world.spawnParticle(Particle.DUST, at, 50, stats.blastRadius() * 0.3, stats.blastRadius() * 0.2, stats.blastRadius() * 0.3, 0, BLOOD);
            world.spawnParticle(Particle.BLOCK, at, 30, 0.4, 0.3, 0.4, Material.REDSTONE_BLOCK.createBlockData());
            world.spawnParticle(Particle.EXPLOSION, at, 1, 0, 0, 0, 0);
            armSplatSound.play(at);
            Controller c = hero.getController();
            LivingEntity self = c != null ? c.getEntity() : null;
            if (self != null) {
                for (LivingEntity victim : Hitbox.sphere(at, stats.blastRadius()).exclude(self).excludeTeammates(self).get()) {
                    if (victim.equals(direct)) continue;
                    hit(hero, victim).damage(stats.blastDamage()).knockback(stats.blastKnockback()).fromLocation(at).execute();
                }
            }
            if (ThreadLocalRandom.current().nextDouble() >= stats.puddleChance()) return;
            RayTraceResult floor = world.rayTraceBlocks(at.clone().add(0, 0.2, 0), new Vector(0, -1, 0), 5.0, FluidCollisionMode.NEVER, true);
            if (floor != null) puddles.add(new Puddle(floor.getHitPosition().toLocation(world).add(0, 0.05, 0)));
        }

        void remove() {
            if (display.isValid()) display.remove();
        }
    }

    /** A puddle of blood that slows any enemy standing in it. */
    private final class Puddle {
        private final Location center;
        private int age;

        Puddle(Location center) {
            this.center = center;
        }

        /** True when it's dried up. */
        boolean tick(Hero hero) {
            age++;
            if (age > puddleTicks) return true;
            World w = center.getWorld();
            ThreadLocalRandom r = ThreadLocalRandom.current();
            for (int i = 0; i < 4; i++) {
                double a = r.nextDouble(Math.PI * 2), d = Math.sqrt(r.nextDouble()) * puddleRadius;
                w.spawnParticle(Particle.DUST, center.clone().add(Math.cos(a) * d, 0, Math.sin(a) * d), 1, 0, 0, 0, 0,
                        r.nextBoolean() ? BLOOD : BLOOD_DARK);
            }
            if (age % 5 != 0) return false;
            Controller c = hero.getController();
            LivingEntity self = c != null ? c.getEntity() : null;
            if (self == null) return false;
            for (LivingEntity victim : Hitbox.sphere(center, puddleRadius + 0.5).exclude(self).excludeTeammates(self).get()) {
                double dy = victim.getLocation().getY() - center.getY();
                if (dy < -0.5 || dy > 1.2) continue; // has to be standing in it
                victim.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 12, puddleSlowness, false, false, true));
                if (age % 15 == 0) w.spawnParticle(Particle.DUST, victim.getLocation().add(0, 0.1, 0), 4, 0.2, 0.05, 0.2, 0, BLOOD);
            }
            return false;
        }
    }

    // ------------------------------------------------------------------ the fire extinguisher

    private void tickSpray(Hero hero) {
        if (sprayLeft <= 0) return;
        sprayLeft--;
        Controller c = hero.getController();
        LivingEntity self = c != null ? c.getEntity() : null;
        if (self == null || hero.isRespawning()) {
            sprayLeft = 0;
            return;
        }
        Location eye = c.getEyeLocation();
        Vector dir = eye.getDirection().normalize();
        World w = eye.getWorld();
        ThreadLocalRandom r = ThreadLocalRandom.current();
        for (int i = 0; i < 5; i++) { // the foam
            Vector p = VectorUtil.randomSpread(dir, 16).normalize();
            w.spawnParticle(Particle.CLOUD, eye.clone().add(p.multiply(r.nextDouble(0.8, sprayRange))), 1, 0.08, 0.08, 0.08, 0.02);
        }
        w.spawnParticle(Particle.SNOWFLAKE, eye.clone().add(dir.clone().multiply(1.3)), 3, 0.12, 0.12, 0.12, 0.08);
        if (sprayLeft % 6 == 0) spraySound.play(eye, c);
        if (sprayLeft % sprayPushInterval == 0) {
            for (LivingEntity victim : Hitbox.cone(eye, dir, sprayCone, sprayRange).exclude(self).excludeTeammates(self).get()) {
                hit(hero, victim).knockback(sprayPush).direction(dir).accumulate().execute();
            }
        }
        // It shoves him the other way - point it at the floor and he floats.
        Vector vel = c.getVelocity().add(dir.clone().multiply(-sprayThrust));
        if (vel.length() > sprayMaxSpeed) vel.normalize().multiply(sprayMaxSpeed);
        c.setVelocity(vel);
        c.setFallDistance(0);
    }

    // ------------------------------------------------------------------ the jetpack

    private void tickJetpack(Hero hero) {
        if (jetLeft <= 0) return;
        jetLeft--;
        Controller c = hero.getController();
        LivingEntity self = c != null ? c.getEntity() : null;
        if (self == null || hero.isRespawning()) {
            jetLeft = 0;
            return;
        }
        Location at = self.getLocation();
        Vector look = at.getDirection();
        Vector flat = look.clone().setY(0);
        if (flat.lengthSquared() < 1.0E-6) flat = new Vector(0, 0, 1);
        Location back = at.clone().add(0, 1.1, 0).subtract(flat.normalize().multiply(0.35));
        World w = at.getWorld();
        if (sputterLeft > 0) { // cut out: he just falls, coughing smoke
            sputterLeft--;
            w.spawnParticle(Particle.LARGE_SMOKE, back, 2, 0.08, 0.08, 0.08, 0.01);
            return;
        }
        if (jetLeft > sputterTicks && ThreadLocalRandom.current().nextDouble() < sputterChance) {
            sputterLeft = sputterTicks;
            sputterSound.play(back, c);
            return;
        }
        Vector v = look.clone().normalize().multiply(jetSpeed);
        v.setY(v.getY() + jetLift);
        c.setVelocity(v);
        c.setFallDistance(0);
        w.spawnParticle(Particle.FLAME, back, 3, 0.06, 0.06, 0.06, 0.02);
        w.spawnParticle(Particle.SMOKE, back, 1, 0.05, 0.05, 0.05, 0.01);
        if (jetLeft % 4 == 0) jetSound.play(back, c);
    }

    // ------------------------------------------------------------------ the hotbar slot looks like what you pulled

    /**
     * The "In the Bag" card (the last hotbar slot) and the secondary slot both take the next item's model and
     * name. The secondary stays a stick underneath (so its cooldown bar keeps working) and glints when it's
     * ready. Re-applied every other tick, since a respawn rebuilds the hotbar.
     */
    private void paint(Hero hero) {
        Controller c = hero.getController();
        if (c == null || !c.isPlayer()) return;
        for (Map.Entry<Integer, me.stolyy.heroes.ability.Ability> e : CosmeticManager.resolvePassiveSlots(hero).entrySet()) {
            if (!(e.getValue() instanceof BagCard)) continue;
            ItemStack card = c.getInventoryItem(e.getKey());
            if (card == null || card.getType().isAir()) break;
            Item shown = upNext() != null ? upNext() : next; // a cycle shows what comes after; rolls show what's next
            Key key = Key.key("minecraft", shown.look);
            if (!key.equals(card.getData(DataComponentTypes.ITEM_MODEL))) card.setData(DataComponentTypes.ITEM_MODEL, key);
            Component label = Component.text(upNext() != null ? "Then: " : "In the bag: ", NamedTextColor.GRAY)
                    .decoration(TextDecoration.ITALIC, false)
                    .append(Component.text(shown.display, shown.color).decorate(TextDecoration.BOLD));
            if (!label.equals(card.getData(DataComponentTypes.CUSTOM_NAME))) card.setData(DataComponentTypes.CUSTOM_NAME, label);
            break;
        }
        ItemStack slot = c.getInventoryItem(CosmeticManager.SLOT_SECONDARY);
        if (slot == null || slot.getType().isAir()) return;
        boolean blades = katanasOut(hero); // Maximum Effort: the slot is Katana Throw for now
        Key key = Key.key("minecraft", blades ? Item.KATANA.look : next.look);
        if (!key.equals(slot.getData(DataComponentTypes.ITEM_MODEL))) slot.setData(DataComponentTypes.ITEM_MODEL, key);
        boolean ready = blades
                ? hero.findAbility(DeadpoolUlt.class).map(DeadpoolUlt::katanaThrowReady).orElse(false)
                : !foodOut && getCooldownObject().isReady((int) hero.getEnergy().getCurrentEnergy());
        Component label = blades
                ? Component.text("Katana Throw", NamedTextColor.RED).decoration(TextDecoration.ITALIC, false).decoration(TextDecoration.BOLD, ready)
                : Component.text(getName() + ": ").decoration(TextDecoration.ITALIC, false)
                        .append(Component.text(next.display, next.color).decoration(TextDecoration.BOLD, ready));
        if (!label.equals(slot.getData(DataComponentTypes.CUSTOM_NAME))) slot.setData(DataComponentTypes.CUSTOM_NAME, label);
        Boolean glint = slot.getData(DataComponentTypes.ENCHANTMENT_GLINT_OVERRIDE);
        if (glint == null || glint != ready) slot.setData(DataComponentTypes.ENCHANTMENT_GLINT_OVERRIDE, ready);
    }

    // ------------------------------------------------------------------ ticking and cleanup

    @Override
    protected void onTick(Hero hero) {
        age++;
        katana.tick(hero);
        grenade.tick(hero);
        cake.tick(hero);
        rocket.tick(hero);
        knives.tick(hero);
        parry.tick(hero);
        peels.removeIf(p -> p.tick(hero));
        kegs.removeIf(Keg::tick);
        arms.removeIf(a -> a.tick(hero));
        puddles.removeIf(p -> p.tick(hero));
        tickHook(hero);
        tickShield(hero);
        tickSpray(hero);
        tickJetpack(hero);
        if (speedLeft > 0 && --speedLeft == 0 && hero.getController() != null) {
            hero.getAttributes().removeSpeedModifier(hero.getController(), SPEED_KEY);
        }
        if (botEatLeft > 0 && --botEatLeft == 0) ateChimichanga(hero);
        if (age % 2 == 0) paint(hero); // a respawn rebuilds the slot
    }

    @Override
    public boolean isIndependent() {
        // Thrown things still land and go off, and peels and kegs stay down, if he's knocked out.
        return !peels.isEmpty() || !kegs.isEmpty() || !arms.isEmpty() || !puddles.isEmpty()
                || grenade.isIndependent() || katana.isIndependent()
                || cake.isIndependent() || rocket.isIndependent() || knives.isIndependent();
    }

    @Override
    public void onDeath(Hero hero) {
        super.onDeath(hero);
        katana.onDeath(hero);
        grenade.onDeath(hero);
        cake.onDeath(hero);
        rocket.onDeath(hero);
        knives.onDeath(hero);
        parry.onDeath(hero);
        endHook();
        shieldLeft = 0;
        sprayLeft = 0;
        jetLeft = 0;
        sputterLeft = 0;
        foodOut = false; // the next item stays rolled
        savedHand = null;
        botEatLeft = 0;
        speedLeft = 0;
        if (hero.getController() != null) hero.getAttributes().removeSpeedModifier(hero.getController(), SPEED_KEY);
    }

    @Override
    public void onOwnerLost(Hero hero) {
        super.onOwnerLost(hero);
        katana.onOwnerLost(hero);
        grenade.onOwnerLost(hero);
        cake.onOwnerLost(hero);
        rocket.onOwnerLost(hero);
        knives.onOwnerLost(hero);
        parry.onOwnerLost(hero);
        endHook();
        shieldLeft = 0;
        sprayLeft = 0;
        jetLeft = 0;
        for (Peel p : peels) p.remove();
        peels.clear();
        for (Keg k : kegs) k.remove();
        kegs.clear();
        for (ArmRocket a : arms) a.remove();
        arms.clear();
        puddles.clear();
        foodOut = false;
        savedHand = null;
        if (hero.getController() != null) hero.getAttributes().removeSpeedModifier(hero.getController(), SPEED_KEY);
    }
}
