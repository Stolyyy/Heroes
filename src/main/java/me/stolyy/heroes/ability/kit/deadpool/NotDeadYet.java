package me.stolyy.heroes.ability.kit.deadpool;

import me.stolyy.heroes.ability.kit.KitStatus;
import me.stolyy.heroes.ability.template.ActiveAbility;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.mechanics.StatusEffects;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.physics.WallDetection;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.CosmeticManager;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.AbstractDisplayBuilder;
import me.stolyy.heroes.vfx.effect.ItemDisplayBuilder;
import me.stolyy.heroes.vfx.effect.ModelRef;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import me.stolyy.heroes.vfx.effect.TextDisplayBuilder;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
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
import java.util.concurrent.ThreadLocalRandom;

/**
 * Not Dead Yet (SMASH). He pulls the pin on a grenade (Skullfire's, {@code grenade_model}) and sticks it to his
 * chest where everyone can see it, with a countdown over his head and quickening beeps; he runs faster while
 * it's on him ({@code fuse_speed_multiplier}). Knocked out before the {@code windup} runs down, it never goes off.
 * As a head he heals {@code head_regen} HP in total, spread over the head time. Then he blows himself up: {@code damage} /
 * {@code knockback} / {@code vertical_knockback} to everyone within {@code blast_radius}, and a crater torn
 * out of the map ({@code crater.*}, it rebuilds later). His body flies apart - armor and guns go bouncing
 * across the floor - and for {@code active_duration} he's just his head: shrunk to {@code head_scale}
 * (shown at {@code head_display_scale}), light ({@code head_knockback_taken}x knockback), slowed
 * ({@code head_speed_multiplier}), and unable to attack or jab. He keeps his jump and gets
 * {@code head_double_jumps} double jump per trip through the air (no parkour). Every landing bounces him back up
 * ({@code bounce_velocity}, unless he's holding jump), drifting {@code hop_speed} toward WASD; Shift bounces on the spot.
 *
 * <p><b>Pull yourself together</b>: the blast throws his two arms and two legs around ({@code limb_launch}). Bounce
 * the head within {@code pickup_radius} of one to reattach it: each arm is a deagle back (one = the right gun in
 * one lane, two = both guns, Double Taps and all), each leg makes the bounces bigger ({@code leg_bounce_bonus},
 * {@code leg_hop_bonus}), and all four regrows him on the spot with a pulse x{@code full_regrow_pulse_multiplier}.
 *
 * <p>For the last {@code parts_return_time} any limbs left fly back to the head, then his body regrows where the
 * head is - at the HP he had (it's not a heal) - with a pulse that shoves people away ({@code regrow_*}).
 * Knocked off the map as a head is a real KO.
 */
public class NotDeadYet extends ActiveAbility implements DeadpoolUlt.Picked {
    private static final Object KEY = new Object();
    private static final Object FUSE_KEY = new Object();
    private static final Particle.DustOptions RED = new Particle.DustOptions(Color.fromRGB(190, 15, 25), 1.2f);

    private final double blastRadius, verticalKnockback, headLaunch, headScale, headKnockbackTaken, headSpeed;
    private final float headDisplayScale;
    private final double bounceVelocity, hopSpeed, regrowRadius, regrowDamage, regrowKnockback;
    private final double headRegen, fuseSpeed;
    private final int durationTicks, returnTicks, windupTicks, headDoubleJumps;
    private final Crater crater;
    private final ModelRef grenadeModel;
    private final float grenadeScale;
    private final SoundEffect windupSound, beepSound, bounceSound, regrowSound;

    private @Nullable ItemDisplay grenade; // primed on his chest during the windup
    private @Nullable TextDisplay fuseLabel;
    private int fuseAge;
    private boolean headless, regrowNaturally;
    private int age, bounceWait;
    private @Nullable ItemDisplay head;
    private final List<Limb> limbs = new ArrayList<>();
    private int armsBack, legsBack;
    private boolean fullRegrow;
    private final double pickupRadius, legBounceBonus, legHopBonus, fullPulseMultiplier, limbLaunch;
    private final int pickupDelayTicks;
    private final float limbScale;
    private final SoundEffect limbSound;
    private ItemStack @Nullable [] savedArmor; // helmet, chest, legs, boots
    private @Nullable ItemStack savedHand;
    private @Nullable Object statusToken;
    private StatusEffects.Spec headSpec; // built on first use (templates.yml is loaded by then)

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
        this.limbSound = SoundEffect.optional(this.config, "visuals.limb_sound");
        this.windupTicks = Math.max(1, (int) Math.round(windupMs / 50.0));
        this.headDoubleJumps = Configs.requireInt(this.config, "head_double_jumps");
        this.crater = new Crater(Configs.requireSection(this.config, "crater"));
        this.grenadeModel = ModelRef.parse(Configs.requireSection(this.config, "grenade_model"));
        this.grenadeScale = (float) Configs.requireDouble(this.config, "grenade_scale");
        this.windupSound = SoundEffect.optional(this.config, "visuals.windup_sound");
        this.beepSound = SoundEffect.optional(this.config, "visuals.beep_sound");
        this.bounceSound = SoundEffect.optional(this.config, "visuals.bounce_sound");
        this.regrowSound = SoundEffect.optional(this.config, "visuals.regrow_sound");
    }

    /** Not Dead Yet wherever it lives: the ult slot itself, or inside the bag-picked ult ({@link DeadpoolUlt}). */
    static java.util.Optional<NotDeadYet> of(Hero hero) {
        java.util.Optional<NotDeadYet> direct = hero.findAbility(NotDeadYet.class);
        if (direct.isPresent()) return direct;
        java.util.Optional<NotDeadYet> stance = hero.findAbility(RedpoolUlt.class).map(RedpoolUlt::notDeadYet);
        return stance.isPresent() ? stance : hero.findAbility(DeadpoolUlt.class).map(DeadpoolUlt::notDeadYet);
    }

    /** How long the ult runs, fuse included (the picker keeps the ult slot busy that long). */
    @Override
    public long ultLengthMs() {
        return windupMs + activeDuration;
    }

    /** True while he's just a head (the guns and the parkour check this). */
    public boolean isHeadless() {
        return headless;
    }

    /** Double jumps he gets per trip through the air as a head. */
    int headDoubleJumps() {
        return headDoubleJumps;
    }

    // ------------------------------------------------------------------ the pin's out

    @Override
    protected void onWindupStart(Hero hero) {
        Controller c = hero.getController();
        clearFuse(hero);
        fuseAge = 0;
        hero.getAttributes().addSpeedMultiplier(c, FUSE_KEY, fuseSpeed); // running around with a live grenade
        windupSound.play(c.getLocation(), c);
        c.sendActionBar(Component.text("...uh oh.", NamedTextColor.RED));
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

    /** Stuck to the front of his chest. */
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
            if (grenade != null || fuseLabel != null) clearFuse(hero); // went off, or got cancelled
            return;
        }
        Controller c = hero.getController();
        if (c == null || c.getEntity() == null) return;
        fuseAge++;
        Location at = chest(c);
        if (grenade != null && grenade.isValid()) {
            grenade.teleport(AbstractDisplayBuilder.canonical(at));
            Quaternionf spin = AbstractDisplayBuilder.yawRotation(c.getLocation().getYaw() + 180f);
            AbstractDisplayBuilder.edit(grenade, t -> new Transformation(t.getTranslation(), spin, t.getScale(), t.getRightRotation()));
        }
        if (fuseLabel != null && fuseLabel.isValid()) fuseLabel.teleport(c.getLocation().add(0, 2.55, 0));
        int left = windupTicks - fuseAge;
        if (fuseAge % 20 == 1) setCountdown(left);
        // Beeps quicken as the fuse burns, each with a red blink.
        int every = left > 40 ? 10 : left > 20 ? 6 : 3;
        if (fuseAge % every == 0) {
            beepSound.play(at);
            at.getWorld().spawnParticle(Particle.DUST, at, 6, 0.08, 0.08, 0.08, 0, RED);
        }
        if (fuseAge % 2 == 0) at.getWorld().spawnParticle(Particle.SMOKE, at, 1, 0.03, 0.03, 0.03, 0.01);
    }

    private void clearFuse(Hero hero) {
        if (hero.getController() != null) hero.getAttributes().removeSpeedModifier(hero.getController(), FUSE_KEY);
        if (grenade != null && grenade.isValid()) grenade.remove();
        grenade = null;
        if (fuseLabel != null && fuseLabel.isValid()) fuseLabel.remove();
        fuseLabel = null;
    }

    // ------------------------------------------------------------------ boom

    @Override
    protected void onActivate(Hero hero) {
        clearFuse(hero);
        Controller c = hero.getController();
        LivingEntity self = c.getEntity();
        Location feet = c.getLocation();
        blast(hero, self, feet.clone().add(0, 1, 0));
        crater.carve(self, feet.clone().add(0, -0.5, 0));
        becomeHead(hero, c, self);
        c.setVelocity(new Vector(0, headLaunch, 0));
        c.sendTitle(Component.text("Not dead yet.", NamedTextColor.RED),
                Component.text("hang on, growing a body", NamedTextColor.GRAY), 0, 30, 10);
    }

    private void blast(Hero hero, LivingEntity self, Location center) {
        World w = center.getWorld();
        double s = blastRadius / 6.0; // effects scale with the blast
        w.spawnParticle(Particle.EXPLOSION_EMITTER, center, (int) Math.max(1, Math.round(2 * s)), 0.8 * s, 0.5 * s, 0.8 * s, 0);
        w.spawnParticle(Particle.FLAME, center, (int) (120 * s), 2.0 * s, 1.5 * s, 2.0 * s, 0.22);
        w.spawnParticle(Particle.LARGE_SMOKE, center, (int) (70 * s), 2.5 * s, 1.6 * s, 2.5 * s, 0.1);
        w.spawnParticle(Particle.DUST, center, (int) (90 * s), 2.5 * s, 1.8 * s, 2.5 * s, 0, RED);
        for (LivingEntity victim : Hitbox.sphere(center, blastRadius).exclude(self).excludeTeammates(self).get()) {
            hit(hero, victim)
                    .damage(damage)
                    .knockback(knockback)
                    .verticalKnockback(verticalKnockback)
                    .fromLocation(center)
                    .execute();
        }
    }

    // ------------------------------------------------------------------ a head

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

        EntityEquipment eq = self.getEquipment();
        savedArmor = eq != null
                ? new ItemStack[] {copy(eq.getHelmet()), copy(eq.getChestplate()), copy(eq.getLeggings()), copy(eq.getBoots())}
                : null;
        savedHand = copy(c.getInventoryItem(CosmeticManager.SLOT_PRIMARY));
        ItemStack offhand = eq != null ? copy(eq.getItemInOffHand()) : null;

        // His body goes flying in pieces: two arms, two legs.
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
        // No jab. Abilities are each gated themselves: the deagles need an arm back, the bag waits for a body.
        if (headSpec == null) headSpec = KitStatus.indefinite("disable", "block_abilities", false);
        statusToken = new Object();
        StatusEffects.applyTo(self, headSpec, statusToken, null, null);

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

    /** The head looks where he looks (NONE renders raw geometry rotated 180, hence the offset). */
    private void faceHead(Controller c) {
        if (head == null || !head.isValid()) return;
        Quaternionf rot = AbstractDisplayBuilder.yawRotation(c.getLocation().getYaw() + 180f);
        float s = headDisplayScale;
        AbstractDisplayBuilder.edit(head, t -> new Transformation(t.getTranslation(), rot, new Vector3f(s, s, s), t.getRightRotation()));
    }

    private static void setScale(LivingEntity self, double value) {
        AttributeInstance a = self.getAttribute(Attribute.SCALE);
        if (a != null && Math.abs(a.getBaseValue() - value) > 1.0E-6) a.setBaseValue(value);
    }

    /** WASD turned into the world (bots just hop the way they face). */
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
        if (self == null) return;
        age++;
        setScale(self, headScale);

        if (bounceWait > 0) bounceWait--;
        // Holding jump: let his own (boosted) jump happen instead of the bounce.
        boolean jumping = self instanceof Player p && p.getCurrentInput().isJump();
        if (bounceWait <= 0 && !jumping && WallDetection.isGrounded(self)) {
            Vector dir = c.isSneaking() ? new Vector() : steer(c);
            // Each leg he's picked back up makes the bounces bigger and faster.
            c.setVelocity(dir.multiply(hopSpeed + legHopBonus * legsBack).setY(bounceVelocity + legBounceBonus * legsBack));
            bounceWait = 5;
            Location at = self.getLocation();
            bounceSound.play(at, c);
            at.getWorld().spawnParticle(Particle.DUST, at.clone().add(0, 0.05, 0), 8, 0.2, 0.02, 0.2, 0, RED);
        }

        // His healing factor works on the head: head_regen HP in total, a little every tick.
        if (!self.isDead() && headRegen > 0) {
            AttributeInstance max = self.getAttribute(Attribute.MAX_HEALTH);
            double cap = max != null ? max.getValue() : self.getHealth();
            if (self.getHealth() < cap) self.setHealth(Math.min(cap, self.getHealth() + headRegen / Math.max(1, durationTicks)));
            if (age % 15 == 0) self.getWorld().spawnParticle(Particle.HEART, headLocation(self).add(0, headDisplayScale * 0.6, 0), 1, 0.15, 0.05, 0.15, 0);
        }

        Location headAt = headLocation(self);
        if (head != null && head.isValid()) head.teleport(AbstractDisplayBuilder.canonical(headAt));
        faceHead(c);
        if (age % 4 == 0) self.getWorld().spawnParticle(Particle.DUST, headAt, 1, 0.1, 0.1, 0.1, 0, RED);

        boolean returning = durationTicks - age <= returnTicks;
        Vector headPos = headAt.toVector();
        // Bounce into a limb to pick it back up - once it's had time to fly off (they're all blown out of
        // the spot the head is in, so without the delay they'd all be "picked up" on the first tick).
        double reach = pickupRadius * pickupRadius;
        for (Limb limb : new ArrayList<>(limbs)) {
            if (limb.collecting || returning || !headless || limb.age < pickupDelayTicks) continue;
            if (limb.pos.distanceSquared(headPos) <= reach) collect(hero, c, limb);
        }
        if (!headless) return; // that was the last one: he's whole again
        limbs.removeIf(l -> l.tick(headPos, returning));
    }

    // ------------------------------------------------------------------ regrow

    @Override
    protected void onActiveExpired(Hero hero) {
        regrowNaturally = true;
    }

    @Override
    protected void onDeactivate(Hero hero) {
        if (!headless) return;
        headless = false;
        Controller c = hero.getController();
        LivingEntity self = c != null ? c.getEntity() : null;
        boolean alive = self != null && !self.isDead() && !hero.isRespawning();

        if (head != null && head.isValid()) head.remove();
        head = null;
        for (Limb l : limbs) l.remove();
        limbs.clear();
        if (statusToken != null) StatusEffects.removeAllFrom(statusToken);
        statusToken = null;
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
            hero.findAbility(TwinDeagles.class).ifPresent(TwinDeagles::resync);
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
        clearFuse(hero); // knocked out with the pin out: it never goes off
    }

    @Override
    protected void onActiveOwnerLost(Hero hero) {
        clearFuse(hero);
    }

    private void regrow(Hero hero, Controller c, LivingEntity self) {
        Location at = self.getLocation();
        World w = at.getWorld();
        regrowSound.play(at, c);
        for (int i = 0; i < 40; i++) {
            double a = i * 0.45;
            w.spawnParticle(Particle.DUST, at.clone().add(Math.cos(a) * 0.6, i * 0.05, Math.sin(a) * 0.6), 1, 0, 0, 0, 0, RED);
        }
        w.spawnParticle(Particle.BLOCK, at.clone().add(0, 1, 0), 30, 0.3, 0.6, 0.3, Material.REDSTONE_BLOCK.createBlockData());
        w.spawnParticle(Particle.POOF, at.clone().add(0, 1, 0), 12, 0.4, 0.6, 0.4, 0.05);
        Location center = at.clone().add(0, 1, 0);
        double m = fullRegrow ? fullPulseMultiplier : 1.0; // pulled himself together: a bigger pulse
        if (fullRegrow) w.spawnParticle(Particle.EXPLOSION, center, 3, 0.6, 0.4, 0.6, 0);
        for (LivingEntity victim : Hitbox.sphere(center, regrowRadius * m).exclude(self).excludeTeammates(self).get()) {
            hit(hero, victim).damage(regrowDamage * m).knockback(regrowKnockback * m).fromLocation(center).execute();
        }
        c.sendActionBar(Component.text(fullRegrow ? "Pulled myself together." : "...and we're back.", NamedTextColor.RED));
    }

    // ------------------------------------------------------------------ pull yourself together

    /** The head touched a limb: it's his again. */
    private void collect(Hero hero, Controller c, Limb limb) {
        limb.collecting = true;
        if (limb.arm) armsBack++;
        else legsBack++;
        int got = armsBack + legsBack;
        Location at = limb.pos.toLocation(limb.world);
        limbSound.play(at, c);
        limb.world.spawnParticle(Particle.DUST, at, 10, 0.2, 0.2, 0.2, 0, RED);
        String what = limb.arm ? (armsBack == 1 ? "Got an arm - a gun's back" : "Both arms - both guns")
                : (legsBack == 1 ? "Got a leg - bouncier" : "Both legs - even bouncier");
        c.sendActionBar(Component.text(what + " (" + got + "/4)", NamedTextColor.RED));
        if (limb.arm && armsBack == 1) {
            // First arm back: the right deagle is back in his hand (it's floating next to his head).
            ItemStack hand = c.getInventoryItem(CosmeticManager.SLOT_PRIMARY);
            if ((hand == null || hand.getType().isAir()) && savedHand != null) c.setInventoryItem(CosmeticManager.SLOT_PRIMARY, savedHand.clone());
        }
        hero.findAbility(TwinDeagles.class).ifPresent(TwinDeagles::resync);
        if (got >= 4) { // pulled himself together: regrow now, with a bigger pulse
            regrowNaturally = true;
            fullRegrow = true;
            deactivateNow(hero);
        }
    }

    /** Arms he's picked back up as a head (each one is a deagle he can shoot). */
    int armsBack() {
        return headless ? armsBack : 2;
    }

    /** One of his limbs: blown off, bouncing around, until the head picks it up (or it flies back at the end). */
    private final class Limb {
        private final World world;
        private final ItemDisplay display;
        private final boolean arm;
        private final Vector spin;
        private final float restYaw;
        private Vector pos, vel;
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
            item.setData(io.papermc.paper.datacomponent.DataComponentTypes.ITEM_MODEL,
                    net.kyori.adventure.key.Key.key("minecraft", arm ? "deadpool_limb_arm" : "deadpool_limb_leg"));
            this.display = ItemDisplayBuilder.create(AbstractDisplayBuilder.canonical(at))
                    .item(item)
                    .transformType(ItemDisplay.ItemDisplayTransform.NONE)
                    .scale(limbScale)
                    .smooth(1, 1)
                    .spawn();
        }

        /** True when it's gone. */
        boolean tick(Vector headPos, boolean returning) {
            age++;
            if (!display.isValid()) return true;
            boolean moving = true;
            if (collecting || returning) {
                Vector to = headPos.clone().subtract(pos);
                if (to.lengthSquared() < 0.09) { // back on the head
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
                if (pos.getY() < world.getMinHeight()) { // fell into the void
                    remove();
                    return true;
                }
                moving = vel.lengthSquared() > 1.0E-3;
            }
            if (moving) {
                rot = new Quaternionf().rotateXYZ((float) spin.getX(), (float) spin.getY(), (float) spin.getZ()).mul(rot);
                if (age % 3 == 0) world.spawnParticle(Particle.DUST, pos.toLocation(world), 1, 0.05, 0.05, 0.05, 0, RED);
            } else {
                // Lying on the floor: on its side, pointing somewhere random, twitching now and then.
                rot = AbstractDisplayBuilder.yawRotation(restYaw).rotateX((float) Math.toRadians(90));
                if (age % 20 == 0) world.spawnParticle(Particle.DUST, pos.toLocation(world).add(0, 0.1, 0), 2, 0.1, 0.02, 0.1, 0, RED);
            }
            display.teleport(AbstractDisplayBuilder.canonical(pos.toLocation(world)));
            Quaternionf r = new Quaternionf(rot);
            AbstractDisplayBuilder.edit(display, t -> new Transformation(t.getTranslation(), r, t.getScale(), t.getRightRotation()));
            return false;
        }

        void remove() {
            if (display.isValid()) display.remove();
        }
    }
}
