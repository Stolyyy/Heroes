package me.stolyy.heroes.ability.kit.gravyjones;

import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.game.GameManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.HeroManager;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.ItemDisplayBuilder;
import me.stolyy.heroes.vfx.effect.ModelRef;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import me.stolyy.heroes.vfx.effect.TextDisplayBuilder;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.block.BlockFace;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;

/**
 * Powder Kegs (SNEAK passive). Press sneak to hurl an explosive barrel a long way. Holds up to
 * {@code max_charges}, regaining one every {@code recharge} seconds.
 *
 * <p>A landed keg starts at 3 HP and loses 1 per second down to 1. Gravy Jones' attacks (his jab
 * and Cannon) deal 1 damage to it and his Whirlpool deals 2; at 0 HP it explodes
 * ({@code explosion_*}), damaging and launching enemies - and launching Gravy himself
 * ({@code self_launch}) for mobility. Enemies can only punch kegs, for at most 1 damage, and a
 * 1 HP keg they break simply pops without exploding.
 *
 * <p>Every explosion chains to every other keg he owns (placed or carried by a Powder Parrot):
 * a visible fuse of sparks races from barrel to barrel and each one goes off
 * {@code chain_delay_ticks} after the last, nearest first.
 *
 * <p>Kegs carried by Powder Parrots are lit: their fuse burns them down to 0 on its own, and any
 * Cannon or Flintlock hit sets one off at once ({@link #shootKeg}).
 */
public class PowderKegs extends BaseAbility {
    private record Pending(Keg keg, Vector from, int dueTick) {}

    private final int maxCharges;
    private final long rechargeMs;
    private final double throwSpeed, throwLift, throwGravity;
    private final long decayMs, lifetimeMs;
    private final double explosionRadius, explosionDamage, explosionKnockback, explosionVertical;
    private final double selfLaunch, selfLaunchRadius;
    private final int chainDelayTicks;
    private final float kegScale, carriedScale;
    private final double modelBottom, modelHeight, modelWidth;
    private final ModelRef kegModel;
    private final SoundEffect throwSound, landSound, explodeSound, popSound, chainSound;

    private final List<Keg> kegs = new ArrayList<>();
    private final List<Pending> chain = new ArrayList<>();
    private int charges;
    private long nextChargeAt;
    private int tick;
    private Hero owner;

    public PowderKegs(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.maxCharges = Configs.requireInt(this.config, "max_charges");
        this.rechargeMs = (long) (Configs.requireDouble(this.config, "recharge") * 1000);
        this.throwSpeed = Configs.requireDouble(this.config, "throw_speed");
        this.throwLift = Configs.requireDouble(this.config, "throw_lift");
        this.throwGravity = Configs.requireDouble(this.config, "throw_gravity");
        this.decayMs = (long) (Configs.requireDouble(this.config, "decay_interval") * 1000);
        this.lifetimeMs = (long) (Configs.requireDouble(this.config, "keg_lifetime") * 1000);
        this.explosionRadius = Configs.requireDouble(this.config, "explosion_radius");
        this.explosionDamage = Configs.requireDouble(this.config, "explosion_damage");
        this.explosionKnockback = Configs.requireDouble(this.config, "explosion_knockback");
        this.explosionVertical = Configs.requireDouble(this.config, "explosion_vertical_knockback");
        this.selfLaunch = Configs.requireDouble(this.config, "self_launch");
        this.selfLaunchRadius = Configs.requireDouble(this.config, "self_launch_radius");
        this.chainDelayTicks = Math.max(1, Configs.requireInt(this.config, "chain_delay_ticks"));
        this.kegScale = (float) Configs.requireDouble(this.config, "keg_scale");
        this.carriedScale = (float) Configs.requireDouble(this.config, "carried_keg_scale");
        this.modelBottom = Configs.requireDouble(this.config, "keg_model_bottom");
        this.modelHeight = Configs.requireDouble(this.config, "keg_model_height");
        this.modelWidth = Configs.requireDouble(this.config, "keg_model_width");
        this.kegModel = ModelRef.parse(Configs.requireSection(this.config, "visuals.keg_model"));
        this.throwSound = SoundEffect.optional(this.config, "visuals.throw_sound");
        this.landSound = SoundEffect.optional(this.config, "visuals.land_sound");
        this.explodeSound = SoundEffect.optional(this.config, "visuals.explode_sound");
        this.popSound = SoundEffect.optional(this.config, "visuals.pop_sound");
        this.chainSound = SoundEffect.optional(this.config, "visuals.chain_sound");
        this.recoveryPopTicks = Configs.requireInt(this.config, "recovery_pop_ticks");
        this.closePopRange = Configs.requireDouble(this.config, "close_pop_range");
        this.enemyPunchDamage = Configs.requireDouble(this.config, "enemy_punch_damage");
        this.charges = maxCharges;
        ALL.add(this);
    }

    private final int recoveryPopTicks;
    private final double closePopRange, enemyPunchDamage;

    /** Every live Powder Kegs (one per Gravy Jones), so any enemy hitbox can find their kegs. */
    private static final java.util.Set<PowderKegs> ALL = java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());

    /**
     * An ability's hitbox (made by {@code source}, cast by {@code caster}) checked for targets: every enemy keg on the
     * ground it reaches - and hasn't already ({@code already}) - loses the ability's {@code keg_break_damage}.
     * Kegs in mid-air or under a parrot can't be broken this way.
     */
    public static void enemyHitboxReach(LivingEntity caster, me.stolyy.heroes.ability.template.BaseAbility source,
                                        java.util.Set<Object> already, java.util.function.Predicate<org.bukkit.util.BoundingBox> reaches) {
        if (ALL.isEmpty()) return;
        Hero casterHero = HeroManager.getHero(caster);
        if (casterHero == null) return;
        for (PowderKegs pk : new ArrayList<>(ALL)) {
            if (pk.owner == null || pk.kegs.isEmpty()) continue;
            LivingEntity gravy = pk.owner.getController() != null ? pk.owner.getController().getEntity() : null;
            if (gravy == null || gravy.getUniqueId().equals(caster.getUniqueId())) continue; // his own are handled by his kit
            if (!caster.getWorld().equals(gravy.getWorld()) || !GameManager.canTarget(caster, gravy)) continue;
            for (Keg keg : new ArrayList<>(pk.kegs)) {
                if (keg.dead || keg.state != Keg.State.PLACED || already.contains(keg)) continue;
                if (!reaches.test(keg.hitBox())) continue;
                already.add(keg);
                pk.enemyDamage(keg, source.kegBreakDamage(casterHero));
            }
        }
    }

    /** Enemy damage to a keg on the ground: it adds up, and at 0 HP the keg just breaks - no explosion. */
    private void enemyDamage(Keg keg, double amount) {
        if (keg.dead || keg.state != Keg.State.PLACED || amount <= 0) return;
        keg.chip += amount;
        while (keg.chip >= 1 - 1.0E-6 && keg.hp > 0) {
            keg.chip -= 1;
            keg.hp--;
        }
        if (keg.chip < 1.0E-6) keg.chip = 0;
        if (keg.hp <= 0) pop(keg);
        else keg.updateLabel();
    }

    @Override
    public boolean isIndependent() {
        return true; // fuses and chains finish even if Gravy is eliminated
    }

    // --- Throwing ------------------------------------------------------------------------------

    @Override
    protected boolean canUse(Hero hero) {
        if (charges > 0) return true;
        hero.getController().sendActionBar(Component.text("No powder kegs left", NamedTextColor.RED));
        return false;
    }

    @Override
    public void perform(Hero hero) {
        owner = hero;
        Controller controller = hero.getController();
        if (charges == maxCharges) nextChargeAt = System.currentTimeMillis() + rechargeMs;
        charges--;
        Location eye = controller.getEyeLocation();
        Vector dir = eye.getDirection().normalize();
        Keg keg = new Keg(eye.getWorld(), eye.toVector().add(dir.clone().multiply(0.8)).subtract(new Vector(0, 0.4, 0)),
                Keg.State.FLYING, 3);
        keg.vel = dir.multiply(throwSpeed).add(new Vector(0, throwLift, 0));
        size(keg, kegScale);
        keg.display = ItemDisplayBuilder.create(keg.location())
                .modelData(kegModel, hero.getSkin().getId())
                .scale(kegScale)
                .smooth(1, 1)
                .spawn();
        kegs.add(keg);
        throwSound.play(eye, controller);
        showCharges(controller);
    }

    /**
     * A keg thrown by something other than his hand (the Kraken's tentacles): it flies from {@code from} with
     * {@code velocity} like a thrown one - blowing the moment it touches an enemy if {@code explodeOnContact} - and
     * otherwise lands as a keg with {@code hp} HP, in his chains like any other. Costs no charges.
     */
    public void lob(Hero hero, Location from, Vector velocity, int hp, boolean explodeOnContact) {
        owner = hero;
        Keg keg = new Keg(from.getWorld(), from.toVector(), Keg.State.FLYING, Math.max(1, Math.min(3, hp)));
        keg.vel = velocity.clone();
        keg.contactFuse = explodeOnContact;
        size(keg, kegScale);
        keg.display = ItemDisplayBuilder.create(keg.location())
                .modelData(kegModel, hero.getSkin().getId())
                .scale(kegScale)
                .smooth(1, 1)
                .spawn();
        kegs.add(keg);
        throwSound.play(from);
    }

    /** His keg model (the Kraken shows one in a tentacle before it throws). */
    public ModelRef kegModel() {
        return kegModel;
    }

    /** The gravity his kegs fly with, per tick (for aiming a lob). */
    public double throwGravity() {
        return throwGravity;
    }

    private void showCharges(Controller controller) {
        StringBuilder s = new StringBuilder("Powder Kegs ");
        for (int i = 0; i < maxCharges; i++) s.append(i < charges ? "●" : "○");
        controller.sendActionBar(Component.text(s.toString(), NamedTextColor.GOLD));
    }

    // --- Per tick -------------------------------------------------------------------------------

    @Override
    protected void onTick(Hero hero) {
        owner = hero;
        tick++;
        long now = System.currentTimeMillis();
        if (charges < maxCharges && now >= nextChargeAt) {
            charges++;
            nextChargeAt = now + rechargeMs;
            showCharges(hero.getController());
        }

        for (Iterator<Pending> it = chain.iterator(); it.hasNext(); ) {
            Pending p = it.next();
            if (tick < p.dueTick()) continue;
            it.remove();
            if (p.keg().dead) continue;
            drawFuse(p.keg().world, p.from(), p.keg().center());
            detonate(hero, p.keg());
        }

        for (Iterator<Keg> it = kegs.iterator(); it.hasNext(); ) {
            Keg keg = it.next();
            if (keg.dead) {
                it.remove();
                continue;
            }
            switch (keg.state) {
                case FLYING -> tickFlying(hero, keg);
                case PLACED -> tickPlaced(keg, now);
                case CARRIED -> tickCarried(hero, keg, now);
            }
            if (keg.dead) it.remove();
        }
    }

    private void tickFlying(Hero hero, Keg keg) {
        keg.flightTicks++;
        keg.vel.setY(keg.vel.getY() - throwGravity);
        moveWithCollision(keg);
        if (keg.contactFuse) { // a Kraken lob: straight into someone and it goes off
            LivingEntity self = hero.getController() != null ? hero.getController().getEntity() : null;
            if (self != null && !Hitbox.sphere(keg.center().toLocation(keg.world), keg.radius + 0.6)
                    .exclude(self).excludeTeammates(self).get().isEmpty()) {
                detonate(hero, keg);
                return;
            }
        }
        if (keg.grounded) land(hero, keg);
        else if (keg.flightTicks > 100) pop(keg); // sailed into the void
        if (!keg.dead && keg.display != null && keg.display.isValid()) keg.display.teleport(displayLocation(keg, kegScale));
    }

    private void tickPlaced(Keg keg, long now) {
        if (now >= keg.expiresAt) {
            pop(keg);
            return;
        }
        if (keg.hp > 1 && now >= keg.nextDecayAt) {
            keg.hp--;
            keg.nextDecayAt = now + decayMs;
            keg.updateLabel();
        }
        // Pushed off a ledge (Whirlpool) - fall until it lands again.
        if (!supported(keg)) {
            keg.vel.setY(keg.vel.getY() - throwGravity);
            keg.vel.setX(0).setZ(0);
            moveWithCollision(keg);
            if (keg.pos.getY() < -128 || (!keg.grounded && keg.vel.getY() < -3)) pop(keg);
        } else {
            keg.vel.zero();
        }
        syncPlaced(keg);
        if (tick % 6 == 0) keg.world.spawnParticle(Particle.SMOKE, keg.center().toLocation(keg.world).add(0, 0.5, 0), 1, 0.05, 0.05, 0.05, 0.01);
    }

    private void tickCarried(Hero hero, Keg keg, long now) {
        if (keg.carrier == null || !keg.carrier.isValid()) return; // the parrot owner handles its loss
        keg.pos = keg.carrier.getLocation().toVector().subtract(new Vector(0, keg.halfHeight * 2 + 0.05, 0));
        if (keg.display != null && keg.display.isValid()) keg.display.teleport(displayLocation(keg, carriedScale));
        if (keg.hpLabel != null && keg.hpLabel.isValid()) keg.hpLabel.teleport(carriedLabelLocation(keg));
        if (keg.fuseMs <= 0) return;

        // The lit fuse: sparks off the top of the barrel, faster as it burns down.
        int every = keg.hp >= 3 ? 4 : keg.hp == 2 ? 2 : 1;
        if (tick % every == 0) {
            Location top = keg.location().add(0, keg.halfHeight * 2, 0);
            keg.world.spawnParticle(Particle.FLAME, top, 1, 0.1, 0.02, 0.1, 0.01);
            keg.world.spawnParticle(Particle.SMOKE, top, 1, 0.05, 0.05, 0.05, 0.01);
            if (keg.hp <= 1) keg.world.spawnParticle(Particle.ELECTRIC_SPARK, top, 2, 0.15, 0.05, 0.15, 0.05);
        }
        if (now < keg.nextDecayAt) return;
        keg.hp--;
        keg.nextDecayAt = now + keg.fuseMs;
        if (keg.hp > 0) {
            keg.updateLabel();
            return;
        }
        // Burnt out: it goes off over whoever is below.
        if (keg.fuseChains) explode(hero, keg);
        else detonate(hero, keg);
    }

    private Location carriedLabelLocation(Keg keg) {
        return keg.location().add(0, keg.top() - keg.pos.getY() + 0.3, 0);
    }

    private boolean supported(Keg keg) {
        return !keg.world.getBlockAt(keg.pos.getBlockX(), (int) Math.floor(keg.pos.getY() - 0.05), keg.pos.getBlockZ()).isPassable();
    }

    /** Moves a keg by its velocity; lands it on top faces, drops it straight down off walls. */
    private void moveWithCollision(Keg keg) {
        keg.grounded = false;
        double len = keg.vel.length();
        if (len < 1.0E-4) return;
        Vector dir = keg.vel.clone().multiply(1.0 / len);
        RayTraceResult hit = keg.world.rayTraceBlocks(keg.location().add(0, 0.05, 0), dir, len, FluidCollisionMode.NEVER, true);
        if (hit == null || hit.getHitBlockFace() == null) {
            keg.pos.add(keg.vel);
            return;
        }
        if (hit.getHitBlockFace() == BlockFace.UP) {
            keg.pos = hit.getHitPosition().clone();
            keg.grounded = true;
            keg.vel.zero();
        } else {
            keg.pos = hit.getHitPosition().clone().subtract(dir.multiply(0.3)).subtract(new Vector(0, 0.05, 0));
            keg.vel.setX(0).setZ(0);
            if (keg.vel.getY() > 0) keg.vel.setY(0);
        }
    }

    private void land(Hero hero, Keg keg) {
        keg.state = Keg.State.PLACED;
        long now = System.currentTimeMillis();
        keg.nextDecayAt = now + decayMs;
        keg.expiresAt = now + lifetimeMs;
        Location at = keg.location();
        float width = (float) (keg.radius * 2);
        float height = (float) (keg.halfHeight * 2);
        keg.box = keg.world.spawn(at, Interaction.class, i -> {
            i.setInteractionWidth(width);
            i.setInteractionHeight(height);
            i.setResponsive(true);
            i.setPersistent(false);
        });
        GravyListener.register(keg.box.getUniqueId(), puncher -> onPunched(keg, puncher));
        keg.hpLabel = TextDisplayBuilder.create(labelLocation(keg))
                .text(Component.text(""))
                .billboard(Display.Billboard.CENTER)
                .transparentBackground()
                .spawn();
        keg.updateLabel();
        landSound.play(at, hero.getController());
    }

    private void syncPlaced(Keg keg) {
        Location at = keg.location();
        if (keg.display != null && keg.display.isValid()) keg.display.teleport(displayLocation(keg, kegScale));
        if (keg.box != null && keg.box.isValid()) keg.box.teleport(at);
        if (keg.hpLabel != null && keg.hpLabel.isValid()) keg.hpLabel.teleport(labelLocation(keg));
    }

    /** Sets a keg's hit size from the model measurements at {@code scale}. */
    private void size(Keg keg, float scale) {
        keg.halfHeight = modelHeight * scale / 2;
        keg.radius = modelWidth * scale / 2;
    }

    /**
     * Where the display entity goes so the barrel's bottom rests on {@code pos}: the model hangs
     * {@code keg_model_bottom} x scale below the display's origin.
     */
    private Location displayLocation(Keg keg, float scale) {
        return keg.location().add(0, modelBottom * scale + 0.02, 0);
    }

    private Location labelLocation(Keg keg) {
        return keg.location().add(0, keg.halfHeight * 2 + 0.3, 0);
    }

    /** A keg hit by a ray: the keg and how far along the ray. */
    record RayKeg(Keg keg, double distance) {}

    /**
     * The nearest live keg the ray passes through within {@code maxDistance}, or null - kegs in
     * mid-air included. A carried keg's parrot counts as part of it.
     */
    @Nullable RayKeg firstKegOnRay(World world, Vector origin, Vector dir, double maxDistance) {
        RayKeg best = null;
        for (Keg keg : kegs) {
            if (keg.dead || !keg.world.equals(world)) continue;
            RayTraceResult hit = keg.hitBox().expand(0.15).rayTrace(origin, dir, maxDistance);
            if (hit == null) continue;
            double along = hit.getHitPosition().distance(origin);
            if (best == null || along < best.distance()) best = new RayKeg(keg, along);
        }
        return best;
    }

    // --- Damage ---------------------------------------------------------------------------------

    private void onPunched(Keg keg, Player puncher) {
        if (keg.dead || owner == null) return;
        if (puncher.getUniqueId().equals(owner.getController().getUniqueId())) {
            damageKeg(owner, keg, 1);
            return;
        }
        Hero punchHero = HeroManager.getHero(puncher);
        if (punchHero == null || !GameManager.canTarget(owner.getController().getEntity(), puncher)) {
            return; // teammates and bystanders can't touch it
        }
        enemyDamage(keg, enemyPunchDamage); // a jab; it breaks without exploding at 0
    }

    /**
     * A Cannon or Flintlock hit. A keg in mid-air (thrown or falling) or under a parrot goes off at
     * once (and chains) for {@code airDamage} (or its full blast if negative); a keg on the ground loses
     * {@code amount} HP like any other hit. A keg shot the moment it leaves his hand ({@code recovery_pop_ticks})
     * or right next to him ({@code close_pop_range}) is a barrel jump: it launches him but hurts nobody.
     */
    void shootKeg(Hero hero, Keg keg, int amount, double airDamage) {
        if (keg.dead) return;
        if (keg.state == Keg.State.PLACED) {
            damageKeg(hero, keg, amount);
            return;
        }
        double blast = airDamage >= 0 ? airDamage : explosionDamage;
        if (keg.state == Keg.State.FLYING) {
            LivingEntity self = hero.getController() != null ? hero.getController().getEntity() : null;
            boolean close = self != null && self.getWorld().equals(keg.world)
                    && keg.distanceTo(self.getLocation().add(0, 1, 0).toVector()) <= closePopRange;
            if (keg.flightTicks <= recoveryPopTicks || close) blast = 0;
        }
        explode(hero, keg, blast);
    }

    /** Gravy Jones' own damage to a keg: at 0 HP it explodes and the chain starts. */
    void damageKeg(Hero hero, Keg keg, int amount) {
        if (keg.dead || keg.state == Keg.State.FLYING) return;
        keg.hp -= amount;
        if (keg.hp <= 0) explode(hero, keg);
        else keg.updateLabel();
    }

    /** Damages every keg (placed or carried) whose centre is within {@code radius} of {@code center}. */
    void damageKegsNear(Hero hero, Location center, double radius, int amount) {
        for (Keg keg : new ArrayList<>(kegs)) {
            if (!keg.dead && keg.state != Keg.State.FLYING && keg.world.equals(center.getWorld())
                    && keg.center().distance(center.toVector()) <= radius) {
                damageKeg(hero, keg, amount);
            }
        }
    }

    /** The nearest live keg (mid-air ones included) within {@code radius} of {@code point}, or null. */
    @Nullable Keg kegNear(World world, Vector point, double radius) {
        Keg best = null;
        double bestD = Double.MAX_VALUE;
        for (Keg keg : kegs) {
            if (keg.dead || !keg.world.equals(world)) continue;
            double d = keg.distanceTo(point); // from the barrel's surface (and its parrot's, when carried)
            if (d <= radius && d < bestD) {
                bestD = d;
                best = keg;
            }
        }
        return best;
    }

    /** Slides placed kegs within {@code radius} toward {@code center} by up to {@code step} blocks (Whirlpool). */
    void pullKegs(Location center, double radius, double step) {
        Vector c = center.toVector();
        for (Keg keg : kegs) {
            if (keg.dead || keg.state != Keg.State.PLACED || !keg.world.equals(center.getWorld())) continue;
            Vector to = c.clone().subtract(keg.pos).setY(0);
            double d = to.length();
            if (d > radius || d < 0.3) continue;
            Vector next = keg.pos.clone().add(to.multiply(Math.min(step, d - 0.3) / d));
            if (!keg.world.getBlockAt(next.getBlockX(), (int) Math.floor(next.getY() + 0.1), next.getBlockZ()).isPassable()) continue;
            keg.pos = next;
        }
    }

    // --- Carried kegs (Powder Parrots) -----------------------------------------------------------

    /**
     * A lit keg hung under {@code carrier}. It starts at {@code hp} and its fuse burns 1 HP every
     * {@code fuseMs}; at 0 it explodes (setting off the rest only if {@code fuseChains}).
     */
    Keg carry(Hero hero, Entity carrier, int hp, long fuseMs, boolean fuseChains) {
        owner = hero;
        Keg keg = new Keg(carrier.getWorld(), carrier.getLocation().toVector(), Keg.State.CARRIED, hp);
        keg.maxHp = hp;
        keg.fuseMs = fuseMs;
        keg.fuseChains = fuseChains;
        keg.nextDecayAt = System.currentTimeMillis() + fuseMs;
        keg.carrier = carrier;
        size(keg, carriedScale);
        keg.pos.subtract(new Vector(0, keg.halfHeight * 2 + 0.05, 0));
        keg.display = ItemDisplayBuilder.create(displayLocation(keg, carriedScale))
                .modelData(kegModel, hero.getSkin().getId())
                .scale(carriedScale)
                .smooth(1, 1)
                .spawn();
        keg.hpLabel = TextDisplayBuilder.create(carriedLabelLocation(keg))
                .text(Component.text(""))
                .billboard(Display.Billboard.CENTER)
                .transparentBackground()
                .teleportDuration(1)
                .spawn();
        keg.updateLabel();
        kegs.add(keg);
        return keg;
    }

    /** A parrot dropped its keg: the fuse goes out and it falls, landing as a normal keg with the HP it had left. */
    void drop(Hero hero, Keg keg) {
        if (keg.dead) return;
        keg.carrier = null;
        keg.state = Keg.State.FLYING;
        keg.vel = new Vector(0, 0, 0);
        keg.hp = Math.max(1, keg.hp);
        keg.fuseMs = 0;
        if (keg.hpLabel != null && keg.hpLabel.isValid()) keg.hpLabel.remove();
        keg.hpLabel = null;
        size(keg, kegScale);
        if (keg.display != null && keg.display.isValid()) {
            keg.display.remove();
            keg.display = ItemDisplayBuilder.create(keg.location())
                    .modelData(kegModel, hero.getSkin().getId())
                    .scale(kegScale)
                    .smooth(1, 1)
                    .spawn();
        }
    }

    /** Removes a carried keg without exploding it (its parrot timed out over the void, etc.). */
    void discard(Keg keg) {
        pop(keg);
    }

    // --- Explosions -----------------------------------------------------------------------------

    /**
     * Detonates {@code keg} now and lights the fuse to every other live keg, nearest first - kegs
     * still in mid-air go off wherever they are when the fuse reaches them.
     */
    void explode(Hero hero, Keg keg) {
        explode(hero, keg, explosionDamage);
    }

    /** As {@link #explode(Hero, Keg)}, with this first keg's blast doing {@code firstDamage} (0 = hurts nobody). */
    void explode(Hero hero, Keg keg, double firstDamage) {
        if (keg.dead) return;
        List<Keg> rest = new ArrayList<>();
        for (Keg k : kegs) {
            if (k != keg && !k.dead && !queued(k)) rest.add(k);
        }
        Vector from = keg.center();
        detonate(hero, keg, firstDamage);
        int due = tick;
        while (!rest.isEmpty()) {
            Vector f = from;
            Keg next = rest.stream().min(Comparator.comparingDouble(k -> k.center().distanceSquared(f))).orElseThrow();
            rest.remove(next);
            due += chainDelayTicks;
            chain.add(new Pending(next, from, due));
            from = next.center();
        }
        if (!chain.isEmpty()) chainSound.play(keg.location());
    }

    private boolean queued(Keg keg) {
        for (Pending p : chain) if (p.keg() == keg) return true;
        return false;
    }

    private void detonate(Hero hero, Keg keg) {
        detonate(hero, keg, explosionDamage);
    }

    private void detonate(Hero hero, Keg keg, double blastDamage) {
        keg.dead = true;
        keg.removeEntities();
        if (keg.carrier != null && keg.carrier.isValid()) keg.carrier.remove(); // takes its parrot with it
        Location at = keg.center().toLocation(keg.world);
        keg.world.spawnParticle(Particle.EXPLOSION, at, 3, 0.6, 0.4, 0.6, 0);
        keg.world.spawnParticle(Particle.FLAME, at, 25, 0.8, 0.5, 0.8, 0.08);
        keg.world.spawnParticle(Particle.LARGE_SMOKE, at, 15, 0.8, 0.5, 0.8, 0.04);
        explodeSound.play(at);

        LivingEntity self = hero.getController().getEntity();
        for (LivingEntity victim : blastDamage <= 0 ? java.util.Set.<LivingEntity>of()
                : Hitbox.sphere(at, explosionRadius).exclude(self).excludeTeammates(self).get()) {
            hit(hero, victim)
                    .damage(blastDamage)
                    .knockback(explosionKnockback)
                    .verticalKnockback(explosionVertical)
                    .fromLocation(at)
                    .execute();
        }
        // Barrel jump: Gravy's own blasts launch him (no damage).
        if (selfLaunch > 0 && self.getWorld().equals(keg.world)
                && self.getLocation().distance(at) <= selfLaunchRadius) {
            Vector away = self.getLocation().toVector().subtract(at.toVector()).setY(0);
            if (away.lengthSquared() > 1.0E-6) away.normalize().multiply(0.5);
            hero.getController().setVelocity(away.setY(selfLaunch));
        }
    }

    private void drawFuse(World world, Vector from, Vector to) {
        Vector delta = to.clone().subtract(from);
        int points = Math.max(2, (int) Math.ceil(delta.length() / 0.35));
        for (int i = 0; i <= points; i++) {
            Location p = from.clone().add(delta.clone().multiply(i / (double) points)).toLocation(world);
            world.spawnParticle(Particle.FLAME, p, 1, 0.02, 0.02, 0.02, 0.005);
            if (i % 2 == 0) world.spawnParticle(Particle.ELECTRIC_SPARK, p, 1, 0.05, 0.05, 0.05, 0.02);
        }
    }

    /** Breaks a keg quietly - no explosion. */
    private void pop(Keg keg) {
        if (keg.dead) return;
        keg.dead = true;
        keg.removeEntities();
        Location at = keg.center().toLocation(keg.world);
        keg.world.spawnParticle(Particle.POOF, at, 8, 0.3, 0.3, 0.3, 0.02);
        popSound.play(at);
    }

    // --- Lifecycle ------------------------------------------------------------------------------

    @Override
    public void onDeath(Hero hero) {
        super.onDeath(hero);
        charges = maxCharges; // respawn with a full belt; placed kegs stay where they are
    }

    @Override
    public void onOwnerLost(Hero hero) {
        ALL.remove(this);
        for (Keg keg : kegs) {
            keg.dead = true;
            keg.removeEntities();
        }
        kegs.clear();
        chain.clear();
    }
}
