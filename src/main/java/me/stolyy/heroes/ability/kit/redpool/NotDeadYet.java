package me.stolyy.heroes.ability.kit.redpool;

import io.papermc.paper.datacomponent.DataComponentTypes;
import me.stolyy.heroes.ability.template.ActiveAbility;
import me.stolyy.heroes.ability.template.ProteanAbility;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.mechanics.StatusEffects;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.physics.WallDetection;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.util.GameConfigManager;
import me.stolyy.heroes.vfx.cosmetic.CosmeticManager;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.AbstractDisplayBuilder;
import me.stolyy.heroes.vfx.effect.ItemDisplayBuilder;
import me.stolyy.heroes.vfx.effect.ModelRef;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import me.stolyy.heroes.vfx.effect.TextDisplayBuilder;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Display;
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
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Not Dead Yet (SMASH deagles form). Primes a grenade on Redpool's chest over {@code windup}
 * seconds, then detonates in a huge blast and crater, reducing him to a bouncing head for
 * {@code active_duration}. Collecting blown-off arms restores his deagles, or with {@link QuickDraw} the dash
 * (first arm) and {@link SwordThrow} (second arm); collecting legs boosts
 * bounce height and speed; collecting all four regrows him immediately with an amplified pulse.
 */
@SuppressWarnings("UnstableApiUsage")
public class NotDeadYet extends ActiveAbility {
    private static final Object KEY = new Object();
    private static final Object FUSE_KEY = new Object();
    private static final Particle.DustOptions RED = new Particle.DustOptions(Color.fromRGB(190, 15, 25), 1.2f);
    private static final Key ARM_MODEL = Key.key("minecraft", "deadpool_limb_arm");
    private static final Key LEG_MODEL = Key.key("minecraft", "deadpool_limb_leg");

    private final double blastRadius;
    private final double verticalKnockback;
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
    private final double headRegen;
    private final double fuseSpeed;
    private final int durationTicks;
    private final int returnTicks;
    private final int windupTicks;
    private final int headDoubleJumps;
    private final double pickupRadius;
    private final int pickupDelayTicks;
    private final double legBounceBonus;
    private final double legHopBonus;
    private final double fullPulseMultiplier;
    private final double limbLaunch;
    private final float limbScale;
    private final Crater crater;
    private final ModelRef grenadeModel;
    private final float grenadeScale;
    private final StatusEffects.Spec headStatus;
    private final SoundEffect windupSound;
    private final SoundEffect beepSound;
    private final SoundEffect bounceSound;
    private final SoundEffect limbSound;
    private final SoundEffect regrowSound;

    private @Nullable ItemDisplay grenade;
    private @Nullable TextDisplay fuseLabel;
    private int fuseAge;
    private boolean headless;
    private boolean regrowNaturally;
    private int age;
    private int bounceWait;
    private @Nullable ItemDisplay head;
    private final List<Limb> limbs = new ArrayList<>();
    private int armsBack;
    private int legsBack;
    private boolean fullRegrow;
    private ItemStack @Nullable [] savedArmor;
    private @Nullable ItemStack savedHand;

    public NotDeadYet(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.blastRadius = Configs.requireDouble(this.config, "blast_radius");
        this.verticalKnockback = Configs.requireDouble(this.config, "vertical_knockback");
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
        this.headRegen = Configs.requireDouble(this.config, "head_regen");
        this.fuseSpeed = Configs.requireDouble(this.config, "fuse_speed_multiplier");
        this.durationTicks = (int) Math.round(Configs.requireDouble(this.config, "active_duration") * 20);
        this.returnTicks = (int) Math.round(Configs.requireDouble(this.config, "parts_return_time") * 20);
        this.pickupRadius = Configs.requireDouble(this.config, "pickup_radius");
        this.pickupDelayTicks = (int) Math.round(Configs.requireDouble(this.config, "pickup_delay") * 20);
        this.legBounceBonus = Configs.requireDouble(this.config, "leg_bounce_bonus");
        this.legHopBonus = Configs.requireDouble(this.config, "leg_hop_bonus");
        this.fullPulseMultiplier = Configs.requireDouble(this.config, "full_regrow_pulse_multiplier");
        this.limbLaunch = Configs.requireDouble(this.config, "limb_launch");
        this.limbScale = (float) Configs.requireDouble(this.config, "limb_scale");
        this.windupTicks = Math.max(1, (int) Math.round(windupMs / 50.0));
        this.headDoubleJumps = Configs.requireInt(this.config, "head_double_jumps");
        this.crater = new Crater(Configs.requireSection(this.config, "crater"));
        this.grenadeModel = ModelRef.parse(Configs.requireSection(this.config, "grenade_model"));
        this.grenadeScale = (float) Configs.requireDouble(this.config, "grenade_scale");
        this.headStatus = StatusEffects.Spec.fromConfigIndefinite(this.config);
        this.windupSound = SoundEffect.optional(this.config, "visuals.windup_sound");
        this.beepSound = SoundEffect.optional(this.config, "visuals.beep_sound");
        this.bounceSound = SoundEffect.optional(this.config, "visuals.bounce_sound");
        this.limbSound = SoundEffect.optional(this.config, "visuals.limb_sound");
        this.regrowSound = SoundEffect.optional(this.config, "visuals.regrow_sound");
    }

    static Optional<NotDeadYet> of(Hero hero) {
        Optional<NotDeadYet> direct = hero.findAbility(NotDeadYet.class);
        if (direct.isPresent()) return direct;
        if (hero.getSmashAbility() instanceof ProteanAbility protean
                && protean.activeForm(hero) instanceof NotDeadYet ndy) {
            return Optional.of(ndy);
        }
        return Optional.empty();
    }

    static boolean isHeadless(Hero hero) {
        return of(hero).map(NotDeadYet::isHeadless).orElse(false);
    }

    static boolean isBusy(Hero hero) {
        return of(hero).map(n -> n.headless || n.isActive() || n.isWindingUp()).orElse(false);
    }

    public boolean isHeadless() {
        return headless;
    }

    int headDoubleJumps() {
        return headDoubleJumps;
    }

    int armsBack() {
        return headless ? armsBack : 2;
    }

    /** Arms he has right now: 2 unless he is a head. */
    static int arms(Hero hero) {
        return of(hero).map(NotDeadYet::armsBack).orElse(2);
    }

    // ------------------------------------------------------------------ windup fuse

    @Override
    protected void onWindupStart(Hero hero) {
        Controller c = hero.getController();
        clearFuse(hero);
        fuseAge = 0;
        hero.getAttributes().addSpeedMultiplier(c, FUSE_KEY, fuseSpeed);
        windupSound.play(c.getLocation(), c);
        c.sendActionBar(GameConfigManager.getMessage("ability.redpool.fuse-lit"));
        grenade = ItemDisplayBuilder.create(AbstractDisplayBuilder.canonical(chest(c)))
                .modelData(grenadeModel, hero.getSkin().getId())
                .scale(grenadeScale)
                .smooth(1, 1)
                .spawn();
        fuseLabel = TextDisplayBuilder.create(c.getLocation().add(0, 2.55, 0))
                .text(Component.text(""))
                .billboard(Display.Billboard.CENTER)
                .transparentBackground()
                .teleportDuration(1)
                .spawn();
        setCountdown(windupTicks);
    }

    private static Location chest(Controller c) {
        Location at = c.getLocation();
        Vector forward = at.getDirection().setY(0);
        if (forward.lengthSquared() < 1.0E-6) forward = new Vector(0, 0, 1);
        return at.clone().add(0, 1.1, 0).add(forward.normalize().multiply(0.33));
    }

    private void setCountdown(int ticksLeft) {
        if (fuseLabel == null || !fuseLabel.isValid()) return;
        int seconds = Math.max(1, (int) Math.ceil(ticksLeft / 20.0));
        fuseLabel.text(Component.text(String.valueOf(seconds), NamedTextColor.RED, TextDecoration.BOLD));
    }

    @Override
    protected void onAlwaysTick(Hero hero) {
        if (!isWindingUp()) {
            if (grenade != null || fuseLabel != null) clearFuse(hero);
            return;
        }
        Controller c = hero.getController();
        fuseAge++;
        Location at = chest(c);
        if (grenade != null && grenade.isValid()) {
            grenade.teleport(AbstractDisplayBuilder.canonical(at));
            Quaternionf spin = AbstractDisplayBuilder.yawRotation(c.getLocation().getYaw() + 180f);
            AbstractDisplayBuilder.edit(grenade,
                    t -> new Transformation(t.getTranslation(), spin, t.getScale(), t.getRightRotation()));
        }
        if (fuseLabel != null && fuseLabel.isValid()) {
            fuseLabel.teleport(c.getLocation().add(0, 2.55, 0));
        }
        int left = windupTicks - fuseAge;
        if (fuseAge % 20 == 1) setCountdown(left);
        int every = left > 40 ? 10 : left > 20 ? 6 : 3;
        if (fuseAge % every == 0) {
            beepSound.play(at);
            at.getWorld().spawnParticle(Particle.DUST, at, 6, 0.08, 0.08, 0.08, 0, RED);
        }
        if (fuseAge % 2 == 0) {
            at.getWorld().spawnParticle(Particle.SMOKE, at, 1, 0.03, 0.03, 0.03, 0.01);
        }
    }

    private void clearFuse(Hero hero) {
        if (hero.getController() != null) {
            hero.getAttributes().removeSpeedModifier(hero.getController(), FUSE_KEY);
        }
        if (grenade != null && grenade.isValid()) grenade.remove();
        grenade = null;
        if (fuseLabel != null && fuseLabel.isValid()) fuseLabel.remove();
        fuseLabel = null;
    }

    // ------------------------------------------------------------------ blast

    @Override
    protected void onActivate(Hero hero) {
        clearFuse(hero);
        Controller c = hero.getController();
        LivingEntity self = c.getEntity();
        Location feet = c.getLocation();
        blast(hero, self, feet.clone().add(0, 1, 0));
        crater.carve(hero, self, feet.clone().add(0, -0.5, 0));
        becomeHead(hero, c, self);
        c.setVelocity(new Vector(0, headLaunch, 0));
    }

    private void blast(Hero hero, LivingEntity self, Location center) {
        World w = center.getWorld();
        double s = blastRadius / 6.0;
        w.spawnParticle(Particle.EXPLOSION_EMITTER, center, (int) Math.max(1, Math.round(2 * s)), 0.8 * s, 0.5 * s, 0.8 * s, 0);
        w.spawnParticle(Particle.FLAME, center, (int) (120 * s), 2.0 * s, 1.5 * s, 2.0 * s, 0.22);
        w.spawnParticle(Particle.LARGE_SMOKE, center, (int) (70 * s), 2.5 * s, 1.6 * s, 2.5 * s, 0.1);
        w.spawnParticle(Particle.DUST, center, (int) (90 * s), 2.5 * s, 1.8 * s, 2.5 * s, 0, RED);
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

    // ------------------------------------------------------------------ headless state

    private static ItemStack air() {
        return new ItemStack(Material.AIR);
    }

    private static @Nullable ItemStack copy(@Nullable ItemStack item) {
        return item == null || item.getType().isAir() ? null : item.clone();
    }

    private void becomeHead(Hero hero, Controller c, LivingEntity self) {
        headless = true;
        regrowNaturally = false;
        age = 0;
        bounceWait = 6;

        // Put the chimichanga away first so the saved hand is the deagle, not a chimichanga model.
        Chimichanga.of(hero).ifPresent(chimi -> chimi.putAwayUneaten(hero));
        EntityEquipment eq = self.getEquipment();
        savedArmor = eq != null
                ? new ItemStack[]{copy(eq.getHelmet()), copy(eq.getChestplate()), copy(eq.getLeggings()), copy(eq.getBoots())}
                : null;
        savedHand = copy(c.getInventoryItem(CosmeticManager.SLOT_PRIMARY));

        Location center = self.getLocation().add(0, 1.0, 0);
        armsBack = 0;
        legsBack = 0;
        fullRegrow = false;
        limbs.add(new Limb(center, true));
        limbs.add(new Limb(center, true));
        limbs.add(new Limb(center, false));
        limbs.add(new Limb(center, false));

        c.setHelmet(air());
        c.setChestplate(air());
        c.setLeggings(air());
        c.setBoots(air());
        c.setInventoryItem(CosmeticManager.SLOT_PRIMARY, air());
        if (eq != null) eq.setItemInOffHand(air());
        c.addPotionEffect(new PotionEffect(PotionEffectType.INVISIBILITY, PotionEffect.INFINITE_DURATION, 0, false, false, false));
        setScale(self, headScale);
        hero.getAttributes().addKnockbackTakenMultiplier(KEY, headKnockbackTaken);
        hero.getAttributes().addSpeedMultiplier(c, KEY, headSpeed);

        // Pass hero as applier so self-status does not trigger opponent feedback or action bar spam.
        StatusEffects.applyTo(self, headStatus, this, hero, null);

        HeroSkin skin = hero.getSkin();
        head = ItemDisplayBuilder.create(AbstractDisplayBuilder.canonical(headLocation(self)))
                .item(HeroSkin.modelItem(skin.getHeadOverride(), Material.SPONGE, hero.getName(), "head", skin.getId()).build())
                .transformType(ItemDisplay.ItemDisplayTransform.NONE)
                .scale(headDisplayScale)
                .smooth(1, 1)
                .spawn();
        faceHead(c);
    }

    private Location headLocation(LivingEntity self) {
        return self.getLocation().add(0, headDisplayScale * 0.5, 0);
    }

    private void faceHead(Controller c) {
        if (head == null || !head.isValid()) return;
        Quaternionf rot = AbstractDisplayBuilder.yawRotation(c.getLocation().getYaw() + 180f);
        float s = headDisplayScale;
        AbstractDisplayBuilder.edit(head,
                t -> new Transformation(t.getTranslation(), rot, new Vector3f(s, s, s), t.getRightRotation()));
    }

    private static void setScale(LivingEntity self, double value) {
        AttributeInstance a = self.getAttribute(Attribute.SCALE);
        if (a != null && Math.abs(a.getBaseValue() - value) > 1.0E-6) {
            a.setBaseValue(value);
        }
    }

    private static void restoreScale(Hero hero) {
        Controller c = hero.getController();
        LivingEntity self = c != null ? c.getEntity() : null;
        if (self != null) {
            setScale(self, hero.getAttributes().getBaseScale());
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

    @Override
    protected void onActiveTick(Hero hero) {
        if (!headless) return;
        Controller c = hero.getController();
        LivingEntity self = c.getEntity();
        age++;
        // One tick after the blast (age 1 is the blast tick): the ult HUD sends its countdown title
        // earlier in a tick, so a title sent from the blast tick itself can be blanked at once.
        if (age == 2) {
            c.sendTitle(GameConfigManager.getMessage("ability.redpool.not-dead-yet-title"),
                    GameConfigManager.getMessage("ability.redpool.not-dead-yet-subtitle"), 0, 30, 10);
        }
        setScale(self, headScale);

        if (bounceWait > 0) bounceWait--;
        boolean jumping = self instanceof Player p && p.getCurrentInput().isJump();
        if (bounceWait <= 0 && !jumping && !QuickDraw.isDashing(hero) && WallDetection.isGrounded(self)) {
            Vector dir = c.isSneaking() ? new Vector() : steer(c);
            c.setVelocity(dir.multiply(hopSpeed + legHopBonus * legsBack).setY(bounceVelocity + legBounceBonus * legsBack));
            bounceWait = 5;
            Location at = self.getLocation();
            bounceSound.play(at, c);
            at.getWorld().spawnParticle(Particle.DUST, at.clone().add(0, 0.05, 0), 8, 0.2, 0.02, 0.2, 0, RED);
        }

        if (!self.isDead() && headRegen > 0) {
            AttributeInstance max = self.getAttribute(Attribute.MAX_HEALTH);
            double cap = max != null ? max.getValue() : self.getHealth();
            if (self.getHealth() < cap) {
                self.setHealth(Math.min(cap, self.getHealth() + headRegen / Math.max(1, durationTicks)));
                RedpoolVfx.notifyHealthChanged(self);
            }
            if (age % 15 == 0) {
                self.getWorld().spawnParticle(Particle.HEART,
                        headLocation(self).add(0, headDisplayScale * 0.6, 0),
                        1, 0.15, 0.05, 0.15, 0);
            }
        }

        Location headAt = headLocation(self);
        if (head != null && head.isValid()) head.teleport(AbstractDisplayBuilder.canonical(headAt));
        faceHead(c);
        if (age % 4 == 0) {
            self.getWorld().spawnParticle(Particle.DUST, headAt, 1, 0.1, 0.1, 0.1, 0, RED);
        }

        boolean returning = durationTicks - age <= returnTicks;
        Vector headPos = headAt.toVector();
        World headWorld = headAt.getWorld();
        double reachSq = pickupRadius * pickupRadius;
        for (Limb limb : new ArrayList<>(limbs)) {
            if (limb.collecting || returning || !headless || limb.age < pickupDelayTicks) continue;
            if (!limb.world.equals(headWorld)) continue;
            if (limb.pos.distanceSquared(headPos) <= reachSq) {
                collect(hero, c, limb);
            }
        }
        if (!headless) return;
        limbs.removeIf(l -> l.tick(headWorld, headPos, returning));
    }

    // ------------------------------------------------------------------ regrow & cleanup

    @Override
    protected void onActiveExpired(Hero hero) {
        regrowNaturally = true;
    }

    @Override
    protected void onDeactivate(Hero hero) {
        if (!headless) {
            restoreScale(hero);
            return;
        }
        headless = false;
        Controller c = hero.getController();
        LivingEntity self = c != null ? c.getEntity() : null;
        boolean alive = self != null && !self.isDead() && !hero.isRespawning();

        if (head != null && head.isValid()) head.remove();
        head = null;
        for (Limb l : limbs) l.remove();
        limbs.clear();
        StatusEffects.removeAllFrom(this);
        hero.getAttributes().removeKnockbackTakenModifier(KEY);
        if (c != null) hero.getAttributes().removeSpeedModifier(c, KEY);

        if (self != null) {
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
            RedpoolPrimary.of(hero).map(RedpoolPrimary::deagles).ifPresent(TwinDeagles::resync);
            if (alive) {
                WallDetection.unstick(c);
                if (regrowNaturally) regrow(hero, c, self);
            }
        }
        savedArmor = null;
        savedHand = null;
        regrowNaturally = false;
        fullRegrow = false;
        armsBack = 0;
        legsBack = 0;
    }

    @Override
    protected void onActiveDeath(Hero hero) {
        clearFuse(hero);
        StatusEffects.removeAllFrom(this);
        restoreScale(hero);
    }

    @Override
    protected void onActiveOwnerLost(Hero hero) {
        clearFuse(hero);
        StatusEffects.removeAllFrom(this);
        restoreScale(hero);
    }

    private void regrow(Hero hero, Controller c, LivingEntity self) {
        Location at = self.getLocation();
        World w = at.getWorld();
        regrowSound.play(at, c);
        for (int i = 0; i < 40; i++) {
            double a = i * 0.45;
            w.spawnParticle(Particle.DUST, at.clone().add(Math.cos(a) * 0.6, i * 0.05, Math.sin(a) * 0.6),
                    1, 0, 0, 0, 0, RED);
        }
        w.spawnParticle(Particle.BLOCK, at.clone().add(0, 1, 0), 30, 0.3, 0.6, 0.3, Material.REDSTONE_BLOCK.createBlockData());
        w.spawnParticle(Particle.POOF, at.clone().add(0, 1, 0), 12, 0.4, 0.6, 0.4, 0.05);

        Location center = at.clone().add(0, 1, 0);
        double mult = fullRegrow ? fullPulseMultiplier : 1.0;
        if (fullRegrow) w.spawnParticle(Particle.EXPLOSION, center, 3, 0.6, 0.4, 0.6, 0);
        for (LivingEntity victim : Hitbox.sphere(center, regrowRadius * mult)
                .exclude(self)
                .excludeTeammates(self)
                .filter(v -> PracticeManager.isWithinPracticeBounds(hero, v.getLocation()))
                .attackDamage(regrowDamage * mult)
                .get()) {
            hit(hero, victim)
                    .damage(regrowDamage * mult)
                    .knockback(regrowKnockback * mult)
                    .fromLocation(center)
                    .execute();
        }
        c.sendActionBar(GameConfigManager.getMessage(fullRegrow ? "ability.redpool.regrow-full" : "ability.redpool.regrow"));
    }

    // ------------------------------------------------------------------ limb pickups

    private void collect(Hero hero, Controller c, Limb limb) {
        limb.collecting = true;
        if (limb.arm) armsBack++;
        else legsBack++;
        int got = armsBack + legsBack;
        Location at = limb.pos.toLocation(limb.world);
        limbSound.play(at, c);
        limb.world.spawnParticle(Particle.DUST, at, 10, 0.2, 0.2, 0.2, 0, RED);
        boolean katanas = hero.findAbility(QuickDraw.class).isPresent();
        String key = limb.arm
                ? (armsBack == 1
                        ? (katanas ? "ability.redpool.limb-arm-first-katana" : "ability.redpool.limb-arm-first")
                        : (katanas ? "ability.redpool.limb-arm-both-katana" : "ability.redpool.limb-arm-both"))
                : (legsBack == 1 ? "ability.redpool.limb-leg-first" : "ability.redpool.limb-leg-both");
        c.sendActionBar(GameConfigManager.getMessage(key, Map.of("got", String.valueOf(got))));
        if (limb.arm && armsBack == 1) {
            ItemStack hand = c.getInventoryItem(CosmeticManager.SLOT_PRIMARY);
            if ((hand == null || hand.getType().isAir()) && savedHand != null) {
                c.setInventoryItem(CosmeticManager.SLOT_PRIMARY, savedHand.clone());
            }
        }
        RedpoolPrimary.of(hero).map(RedpoolPrimary::deagles).ifPresent(TwinDeagles::resync);
        if (got >= 4) {
            regrowNaturally = true;
            fullRegrow = true;
            deactivateNow(hero);
        }
    }

    private final class Limb {
        private final World world;
        private final ItemDisplay display;
        private final boolean arm;
        private final Vector spin;
        private final float restYaw;
        private Vector pos;
        private Vector vel;
        private Quaternionf rot = new Quaternionf();
        private boolean collecting;
        private int age;

        Limb(Location at, boolean arm) {
            ThreadLocalRandom r = ThreadLocalRandom.current();
            this.world = at.getWorld();
            this.pos = at.toVector();
            this.arm = arm;
            Vector out = new Vector(r.nextDouble(-1, 1), 0, r.nextDouble(-1, 1));
            if (out.lengthSquared() < 1.0E-4) out = new Vector(1, 0, 0);
            double speed = limbLaunch * (0.7 + r.nextDouble() * 0.6);
            this.vel = out.normalize().multiply(speed).setY(0.45 + r.nextDouble() * 0.35);
            this.spin = new Vector(r.nextDouble(-0.5, 0.5), r.nextDouble(-0.5, 0.5), r.nextDouble(-0.5, 0.5));
            this.restYaw = (float) r.nextDouble(360);
            ItemStack item = new ItemStack(Material.STICK);
            item.setData(DataComponentTypes.ITEM_MODEL, arm ? ARM_MODEL : LEG_MODEL);
            this.display = ItemDisplayBuilder.create(AbstractDisplayBuilder.canonical(at))
                    .item(item)
                    .transformType(ItemDisplay.ItemDisplayTransform.NONE)
                    .scale(limbScale)
                    .smooth(1, 1)
                    .spawn();
        }

        boolean tick(World headWorld, Vector headPos, boolean returning) {
            age++;
            if (Bukkit.getWorld(world.getUID()) == null || !display.isValid() || !world.equals(headWorld)) {
                remove();
                return true;
            }
            boolean moving = true;
            if (collecting || returning) {
                Vector to = headPos.clone().subtract(pos);
                if (to.lengthSquared() < 0.09) {
                    remove();
                    return true;
                }
                pos.add(to.multiply(collecting ? 0.45 : 0.3));
            } else {
                vel.setY(vel.getY() - 0.05);
                Vector next = pos.clone().add(vel);
                Block below = world.getBlockAt(next.getBlockX(), (int) Math.floor(next.getY() - 0.15), next.getBlockZ());
                if (vel.getY() < 0 && !below.isPassable()) {
                    next.setY(below.getY() + 1.15);
                    vel.setY(-vel.getY() * 0.35);
                    vel.setX(vel.getX() * 0.6);
                    vel.setZ(vel.getZ() * 0.6);
                    if (Math.abs(vel.getY()) < 0.08) vel.setY(0);
                }
                pos = next;
                if (pos.getY() < world.getMinHeight()) {
                    remove();
                    return true;
                }
                moving = vel.lengthSquared() > 1.0E-3;
            }
            if (moving) {
                rot = new Quaternionf()
                        .rotateXYZ((float) spin.getX(), (float) spin.getY(), (float) spin.getZ())
                        .mul(rot);
                if (age % 3 == 0) {
                    world.spawnParticle(Particle.DUST, pos.toLocation(world), 1, 0.05, 0.05, 0.05, 0, RED);
                }
            } else {
                rot = AbstractDisplayBuilder.yawRotation(restYaw).rotateX((float) Math.toRadians(90));
                if (age % 20 == 0) {
                    world.spawnParticle(Particle.DUST, pos.toLocation(world).add(0, 0.1, 0), 2, 0.1, 0.02, 0.1, 0, RED);
                }
            }
            display.teleport(AbstractDisplayBuilder.canonical(pos.toLocation(world)));
            Quaternionf r = new Quaternionf(rot);
            AbstractDisplayBuilder.edit(display,
                    t -> new Transformation(t.getTranslation(), r, t.getScale(), t.getRightRotation()));
            return false;
        }

        void remove() {
            if (display.isValid()) display.remove();
        }
    }
}
