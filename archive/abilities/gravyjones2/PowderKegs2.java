package me.stolyy.heroes.ability.kit.gravyjones2;

import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.ability.kit.gravyjones.GravyListener;
import me.stolyy.heroes.ability.kit.gravyjones.KegHost;
import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.game.Game;
import me.stolyy.heroes.game.GameManager;
import me.stolyy.heroes.game.GameState;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.game.TeamColor;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.physics.HitboxTargets;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.util.GameConfigManager;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.DisplayTags;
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
import org.bukkit.entity.Interaction;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Gravy Jones 2's Secondary ({@code type: powderkegs2}): time-based powder kegs. Landed barrels
 * count down {@code fuse_seconds} and explode when the fuse hits 0; Gravy's own hits shave
 * {@code fuse_shave_per_damage} seconds off the fuse proportionally to damage (exploding early if
 * shaved to 0), while shooting a flying keg mid-air detonates it instantly. Enemies can destroy
 * placed kegs quietly by dealing {@code enemy_break_hp} total damage.
 */
public class PowderKegs2 extends BaseAbility implements KegHost {
    private record Pending(TimedKeg keg, Vector from, int dueTick) {}

    private final int maxCharges;
    private final long rechargeMs;
    private final double throwSpeed, throwLift, throwGravity;
    private final double fuseSeconds;
    private final double fuseShavePerDamage;
    private final double enemyBreakHp;
    private final double explosionRadius, explosionDamage, explosionKnockback, explosionVertical;
    private final double selfLaunch, selfLaunchRadius;
    private final int chainDelayTicks;
    private final int recoveryPopTicks;
    private final double closePopRange, enemyPunchDamage, enemyAbilityDamageScale;
    private final float kegScale;
    private final double modelBottom, modelHeight, modelWidth;
    private final ModelRef kegModel;
    private final SoundEffect throwSound, landSound, explodeSound, popSound, chainSound;

    private final List<TimedKeg> kegs = new ArrayList<>();
    private final List<Pending> chain = new ArrayList<>();
    private int charges;
    private long nextChargeAt;
    private int tick;
    private Hero owner;
    private boolean ownerLost;

    public PowderKegs2(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.maxCharges = Configs.requireInt(this.config, "max_charges");
        this.rechargeMs = (long) (Configs.requireDouble(this.config, "recharge") * 1000);
        this.throwSpeed = Configs.requireDouble(this.config, "throw_speed");
        this.throwLift = Configs.requireDouble(this.config, "throw_lift");
        this.throwGravity = Configs.requireDouble(this.config, "throw_gravity");
        this.fuseSeconds = Configs.requireDouble(this.config, "fuse_seconds");
        this.fuseShavePerDamage = Configs.requireDouble(this.config, "fuse_shave_per_damage");
        this.enemyBreakHp = Configs.requireDouble(this.config, "enemy_break_hp");
        this.explosionRadius = Configs.requireDouble(this.config, "explosion_radius");
        this.explosionDamage = Configs.requireDouble(this.config, "explosion_damage");
        this.explosionKnockback = Configs.requireDouble(this.config, "explosion_knockback");
        this.explosionVertical = Configs.requireDouble(this.config, "explosion_vertical_knockback");
        this.selfLaunch = Configs.requireDouble(this.config, "self_launch");
        this.selfLaunchRadius = Configs.requireDouble(this.config, "self_launch_radius");
        this.chainDelayTicks = Math.max(1, Configs.requireInt(this.config, "chain_delay_ticks"));
        this.recoveryPopTicks = Configs.requireInt(this.config, "recovery_pop_ticks");
        this.closePopRange = Configs.requireDouble(this.config, "close_pop_range");
        this.enemyPunchDamage = Configs.requireDouble(this.config, "enemy_punch_damage");
        this.enemyAbilityDamageScale = Configs.requireDouble(this.config, "enemy_ability_damage_scale");
        this.kegScale = (float) Configs.requireDouble(this.config, "keg_scale");
        this.modelBottom = Configs.requireDouble(this.config, "keg_model_bottom");
        this.modelHeight = Configs.requireDouble(this.config, "keg_model_height");
        this.modelWidth = Configs.requireDouble(this.config, "keg_model_width");
        this.kegModel = ModelRef.parse(Configs.requireSection(this.config, "visuals.keg_model"));
        this.throwSound = SoundEffect.optional(this.config, "visuals.throw_sound");
        this.landSound = SoundEffect.optional(this.config, "visuals.land_sound");
        this.explodeSound = SoundEffect.optional(this.config, "visuals.explode_sound");
        this.popSound = SoundEffect.optional(this.config, "visuals.pop_sound");
        this.chainSound = SoundEffect.optional(this.config, "visuals.chain_sound");
        this.charges = maxCharges;
    }

    @Override
    public boolean isIndependent() {
        return true;
    }

    @Override
    protected boolean canUse(Hero hero) {
        if (charges > 0) return true;
        hero.getController().sendActionBar(GameConfigManager.getMessage("ability.gravyjones.no-kegs"));
        return false;
    }

    @Override
    public void perform(Hero hero) {
        owner = hero;
        Controller controller = hero.getController();
        Location eye = controller.getEyeLocation();
        Vector dir = eye.getDirection().normalize();
        Location spawnLoc = eye.clone().add(dir.clone().multiply(0.8)).subtract(0, 0.4, 0);
        if (!PracticeManager.isWithinPracticeBounds(hero, spawnLoc)) {
            if (!PracticeManager.isWithinPracticeBounds(hero, eye)) return;
            spawnLoc = eye.clone();
        }
        if (charges == maxCharges) nextChargeAt = System.currentTimeMillis() + rechargeMs;
        charges--;
        spawnFlyingKeg(hero, spawnLoc, dir.multiply(throwSpeed).add(new Vector(0, throwLift, 0)), fuseSeconds, false);
        throwSound.play(eye, controller);
        showCharges(controller);
    }

    @Override
    public void lob(Hero hero, Location from, Vector velocity, int hp, boolean explodeOnContact) {
        if (ownerLost || !PracticeManager.isWithinPracticeBounds(hero, from)) return;
        owner = hero;
        double initialFuse = Math.max(1.0, fuseSeconds * (hp / 3.0));
        spawnFlyingKeg(hero, from, velocity.clone(), initialFuse, explodeOnContact);
        throwSound.play(from);
    }

    private void spawnFlyingKeg(Hero hero, Location from, Vector velocity, double initialFuseSec, boolean contactFuse) {
        TimedKeg keg = new TimedKeg(from.getWorld(), from.toVector(), initialFuseSec, enemyBreakHp);
        keg.vel = velocity;
        keg.contactFuse = contactFuse;
        keg.halfHeight = modelHeight * kegScale / 2;
        keg.radius = modelWidth * kegScale / 2;
        keg.display = ItemDisplayBuilder.create(keg.location())
                .modelData(kegModel, hero.getSkin().getId())
                .scale(kegScale)
                .smooth(1, 1)
                .spawn();
        kegs.add(keg);
    }

    @Override
    public ModelRef kegModel() {
        return kegModel;
    }

    @Override
    public double throwGravity() {
        return throwGravity;
    }

    private void showCharges(Controller controller) {
        StringBuilder pips = new StringBuilder();
        for (int i = 0; i < maxCharges; i++) pips.append(i < charges ? "●" : "○");
        controller.sendActionBar(GameConfigManager.getMessage(
                "ability.gravyjones.keg-charges", Map.of("pips", pips.toString())));
    }

    @Override
    protected void onTick(Hero hero) {
        if (ownerLost) return;
        owner = hero;
        tick++;
        long now = System.currentTimeMillis();
        if (charges < maxCharges && now >= nextChargeAt) {
            charges++;
            nextChargeAt = now + rechargeMs;
            if (!hero.isEliminated()) showCharges(hero.getController());
        }

        for (Pending p : new ArrayList<>(chain)) {
            if (ownerLost) return;
            if (tick < p.dueTick()) continue;
            chain.remove(p);
            if (p.keg().dead) continue;
            drawFuse(p.keg().world, p.from(), p.keg().center());
            detonate(hero, p.keg(), explosionDamage);
        }

        for (TimedKeg keg : new ArrayList<>(kegs)) {
            if (ownerLost) return;
            if (keg.dead) {
                kegs.remove(keg);
                continue;
            }
            if (!keg.placed) tickFlying(hero, keg);
            else tickPlaced(hero, keg);
            if (keg.dead) kegs.remove(keg);
        }
    }

    private void tickFlying(Hero hero, TimedKeg keg) {
        keg.flightTicks++;
        keg.vel.setY(keg.vel.getY() - throwGravity);
        moveWithCollision(keg);
        if (!PracticeManager.isWithinPracticeBounds(hero, keg.location())) {
            pop(keg);
            return;
        }
        if (keg.contactFuse) {
            LivingEntity self = hero.getController() != null ? hero.getController().getEntity() : null;
            if (self != null && !Hitbox.sphere(keg.center().toLocation(keg.world), keg.radius + 0.6)
                    .exclude(self)
                    .excludeTeammates(self)
                    .filter(v -> PracticeManager.isWithinPracticeBounds(hero, v.getLocation()))
                    .harmless()
                    .get().isEmpty()) {
                explode(hero, keg, explosionDamage);
                return;
            }
        }
        if (keg.grounded) land(hero, keg);
        else if (keg.flightTicks > 100) pop(keg);
        if (!keg.dead && keg.display != null && keg.display.isValid()) {
            keg.display.teleport(displayLocation(keg));
        }
    }

    private void tickPlaced(Hero hero, TimedKeg keg) {
        if (!PracticeManager.isWithinPracticeBounds(hero, keg.location())) {
            pop(keg);
            return;
        }
        keg.fuseTicksLeft--;
        if (keg.fuseTicksLeft <= 0) {
            explode(hero, keg, explosionDamage);
            return;
        }
        if (!supported(keg)) {
            keg.vel.setY(keg.vel.getY() - throwGravity);
            keg.vel.setX(0).setZ(0);
            moveWithCollision(keg);
            if (keg.pos.getY() < -128 || (!keg.grounded && keg.vel.getY() < -3)
                    || !PracticeManager.isWithinPracticeBounds(hero, keg.location())) {
                pop(keg);
                return;
            }
        } else {
            keg.vel.zero();
        }
        syncPlaced(keg);
        if (tick % 4 == 0) {
            keg.updateLabel();
            keg.world.spawnParticle(Particle.FLAME, keg.center().toLocation(keg.world).add(0, 0.55, 0),
                    1, 0.04, 0.04, 0.04, 0.01);
        }
    }

    private boolean supported(TimedKeg keg) {
        return !keg.world.getBlockAt(keg.pos.getBlockX(), (int) Math.floor(keg.pos.getY() - 0.05), keg.pos.getBlockZ()).isPassable();
    }

    private void moveWithCollision(TimedKeg keg) {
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

    private void land(Hero hero, TimedKeg keg) {
        Location at = keg.location();
        if (!PracticeManager.isWithinPracticeBounds(hero, at)) {
            pop(keg);
            return;
        }
        keg.placed = true;
        float width = (float) (keg.radius * 2);
        float height = (float) (keg.halfHeight * 2);
        keg.box = keg.world.spawn(at, Interaction.class, i -> {
            i.setInteractionWidth(width);
            i.setInteractionHeight(height);
            i.setResponsive(true);
            i.setPersistent(false);
            DisplayTags.tag(i, DisplayTags.VFX_DISPLAY);
        });
        GravyListener.register(keg.box.getUniqueId(), puncher -> onPunched(keg, puncher));
        keg.worldTarget = new HitboxTargets.WorldTarget() {
            @Override public UUID targetId() { return keg.id; }
            @Override public World world() { return keg.world; }
            @Override public BoundingBox boundingBox() { return keg.hitBox(); }
            @Override public boolean isTargetable() { return !keg.dead && keg.placed; }
            @Override public void onAbilityHit(LivingEntity caster, double damage) {
                onEnemyAbilityHit(keg, caster, damage);
            }
        };
        HitboxTargets.register(keg.worldTarget);
        keg.hpLabel = TextDisplayBuilder.create(labelLocation(keg))
                .text(Component.text(""))
                .billboard(Display.Billboard.CENTER)
                .transparentBackground()
                .spawn();
        keg.updateLabel();
        landSound.play(at, hero.getController());
    }

    private void syncPlaced(TimedKeg keg) {
        Location at = keg.location();
        if (keg.display != null && keg.display.isValid()) keg.display.teleport(displayLocation(keg));
        if (keg.box != null && keg.box.isValid()) keg.box.teleport(at);
        if (keg.hpLabel != null && keg.hpLabel.isValid()) keg.hpLabel.teleport(labelLocation(keg));
    }

    private Location displayLocation(TimedKeg keg) {
        return keg.location().add(0, modelBottom * kegScale + 0.02, 0);
    }

    private Location labelLocation(TimedKeg keg) {
        return keg.location().add(0, keg.halfHeight * 2 + 0.3, 0);
    }

    @Override
    public @Nullable RayHit firstKegOnRay(World world, Vector origin, Vector dir, double maxDistance) {
        RayHit best = null;
        for (TimedKeg keg : kegs) {
            if (keg.dead || !keg.world.equals(world)) continue;
            RayTraceResult hit = keg.hitBox().expand(0.15).rayTrace(origin, dir, maxDistance);
            if (hit == null) continue;
            double along = hit.getHitPosition().distance(origin);
            if (best == null || along < best.distance()) best = new RayHit(keg, along);
        }
        return best;
    }

    @Override
    public @Nullable Object kegNear(World world, Vector point, double radius) {
        TimedKeg best = null;
        double bestD = Double.MAX_VALUE;
        for (TimedKeg keg : kegs) {
            if (keg.dead || !keg.world.equals(world)) continue;
            double d = keg.distanceTo(point);
            if (d <= radius && d < bestD) {
                bestD = d;
                best = keg;
            }
        }
        return best;
    }

    @Override
    public void shootKeg(Hero hero, Object kegObj, int amount, double airDamage) {
        if (!(kegObj instanceof TimedKeg keg) || keg.dead || ownerLost) return;
        if (keg.placed) {
            shaveFuse(hero, keg, amount);
            return;
        }
        double blast = airDamage >= 0 ? airDamage : explosionDamage;
        LivingEntity self = hero.getController() != null ? hero.getController().getEntity() : null;
        boolean close = self != null && self.getWorld().equals(keg.world)
                && keg.distanceTo(self.getLocation().add(0, 1, 0).toVector()) <= closePopRange;
        if (keg.flightTicks <= recoveryPopTicks || close) blast = 0;
        explode(hero, keg, blast);
    }

    private void shaveFuse(Hero hero, TimedKeg keg, double damageAmount) {
        if (keg.dead || !keg.placed || ownerLost) return;
        int shaveTicks = (int) Math.round(damageAmount * fuseShavePerDamage * Heroes.TICKS_PER_SECOND);
        keg.fuseTicksLeft -= shaveTicks;
        if (keg.fuseTicksLeft <= 0) {
            explode(hero, keg, explosionDamage);
        } else {
            keg.updateLabel();
            chainSound.play(keg.location(), hero.getController());
        }
    }

    @Override
    public void damageKegsNear(Hero hero, Location center, double radius, int amount) {
        for (TimedKeg keg : new ArrayList<>(kegs)) {
            if (ownerLost) return;
            if (!keg.dead && keg.placed && keg.world.equals(center.getWorld())
                    && keg.center().distance(center.toVector()) <= radius) {
                shaveFuse(hero, keg, amount);
            }
        }
    }

    @Override
    public void pullKegs(Location center, double radius, double step) {
        Vector c = center.toVector();
        for (TimedKeg keg : new ArrayList<>(kegs)) {
            if (keg.dead || !keg.placed || !keg.world.equals(center.getWorld())) continue;
            Vector to = c.clone().subtract(keg.pos).setY(0);
            double d = to.length();
            if (d > radius || d < 0.3) continue;
            Vector next = keg.pos.clone().add(to.multiply(Math.min(step, d - 0.3) / d));
            if (!keg.world.getBlockAt(next.getBlockX(), (int) Math.floor(next.getY() + 0.1), next.getBlockZ()).isPassable()) continue;
            if (owner != null && !PracticeManager.isWithinPracticeBounds(owner, next.toLocation(keg.world))) continue;
            keg.pos = next;
        }
    }

    private boolean onPunched(TimedKeg keg, Player puncher) {
        if (keg.dead || !keg.placed || owner == null || ownerLost) return false;
        if (!keg.world.equals(puncher.getWorld())) return false;
        Controller ownerController = owner.getController();
        UUID ownerId = ownerController != null ? ownerController.getUniqueId() : null;
        if (ownerId != null && puncher.getUniqueId().equals(ownerId)) {
            shaveFuse(owner, keg, 1.0);
            return true;
        }
        if (!isEnemyOfOwner(puncher, keg.world)) return false;
        keg.enemyHp -= enemyPunchDamage;
        if (keg.enemyHp <= 0) pop(keg);
        return true;
    }

    private void onEnemyAbilityHit(TimedKeg keg, LivingEntity caster, double abilityDamage) {
        double amount = abilityDamage * enemyAbilityDamageScale;
        if (keg.dead || !keg.placed || ownerLost || amount <= 0) return;
        if (!isEnemyOfOwner(caster, keg.world)) return;
        keg.enemyHp -= amount;
        if (keg.enemyHp <= 0) pop(keg);
    }

    private boolean isEnemyOfOwner(LivingEntity actor, World kegWorld) {
        if (owner == null || actor == null || !kegWorld.equals(actor.getWorld())) return false;
        Controller ownerController = owner.getController();
        UUID ownerId = ownerController != null ? ownerController.getUniqueId() : null;
        if (ownerId == null || actor.getUniqueId().equals(ownerId)) return false;
        if (!Hitbox.isAlive(actor)) return false;

        Game actorGame = GameManager.getEntityGame(actor);
        Game ownerGame = GameManager.getEntityGame(ownerId);
        if (actorGame == null || !actorGame.equals(ownerGame)) return false;
        if (actorGame.gameState() != GameState.IN_PROGRESS) return false;

        TeamColor actorTeam = actorGame.combatColor(actor.getUniqueId());
        TeamColor ownerTeam = actorGame.combatColor(ownerId);
        if (actorTeam == null || ownerTeam == null) return false;
        if (actorTeam == ownerTeam) return actorGame.friendlyFire(actor.getUniqueId());
        return true;
    }

    private void explode(Hero hero, TimedKeg keg, double firstDamage) {
        if (keg.dead || ownerLost) return;
        List<TimedKeg> rest = new ArrayList<>();
        for (TimedKeg k : kegs) {
            if (k != keg && !k.dead && !queued(k)) rest.add(k);
        }
        Vector from = keg.center();
        detonate(hero, keg, firstDamage);
        if (ownerLost) return;
        int due = tick;
        while (!rest.isEmpty()) {
            Vector f = from;
            TimedKeg next = rest.stream().min(Comparator.comparingDouble(k -> k.center().distanceSquared(f))).orElseThrow();
            rest.remove(next);
            if (next.dead) continue;
            due += chainDelayTicks;
            chain.add(new Pending(next, from, due));
            from = next.center();
        }
        if (!chain.isEmpty()) chainSound.play(keg.location());
    }

    private boolean queued(TimedKeg keg) {
        for (Pending p : chain) if (p.keg() == keg) return true;
        return false;
    }

    private void detonate(Hero hero, TimedKeg keg, double blastDamage) {
        keg.dead = true;
        keg.removeEntities();
        Location at = keg.center().toLocation(keg.world);
        keg.world.spawnParticle(Particle.EXPLOSION, at, 3, 0.6, 0.4, 0.6, 0);
        keg.world.spawnParticle(Particle.FLAME, at, 25, 0.8, 0.5, 0.8, 0.08);
        keg.world.spawnParticle(Particle.LARGE_SMOKE, at, 15, 0.8, 0.5, 0.8, 0.04);
        explodeSound.play(at);

        Controller controller = hero.getController();
        LivingEntity self = controller != null ? controller.getEntity() : null;
        if (self == null) return;

        if (blastDamage > 0 && PracticeManager.isWithinPracticeBounds(hero, at)) {
            for (LivingEntity victim : Hitbox.sphere(at, explosionRadius)
                    .exclude(self)
                    .excludeTeammates(self)
                    .filter(v -> PracticeManager.isWithinPracticeBounds(hero, v.getLocation()))
                    .attackDamage(blastDamage)
                    .get()) {
                hit(hero, victim)
                        .damage(blastDamage)
                        .knockback(explosionKnockback)
                        .verticalKnockback(explosionVertical)
                        .fromLocation(at)
                        .execute();
            }
        }
        if (!hero.isEliminated() && !hero.isRespawning()
                && selfLaunch > 0 && self.getWorld().equals(keg.world)
                && self.getLocation().distance(at) <= selfLaunchRadius) {
            Vector away = self.getLocation().toVector().subtract(at.toVector()).setY(0);
            if (away.lengthSquared() > 1.0E-6) away.normalize().multiply(0.5);
            controller.setVelocity(away.setY(selfLaunch));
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

    private void pop(TimedKeg keg) {
        if (keg.dead) return;
        keg.dead = true;
        keg.removeEntities();
        Location at = keg.center().toLocation(keg.world);
        keg.world.spawnParticle(Particle.POOF, at, 8, 0.3, 0.3, 0.3, 0.02);
        popSound.play(at);
    }

    @Override
    public void onDeath(Hero hero) {
        super.onDeath(hero);
        charges = maxCharges;
    }

    @Override
    public void onOwnerLost(Hero hero) {
        ownerLost = true;
        for (TimedKeg keg : new ArrayList<>(kegs)) {
            keg.dead = true;
            keg.removeEntities();
        }
        kegs.clear();
        chain.clear();
    }

    private static final class TimedKeg {
        final UUID id = UUID.randomUUID();
        final World world;
        Vector pos;
        Vector vel = new Vector();
        boolean placed;
        boolean grounded;
        boolean contactFuse;
        boolean dead;
        int flightTicks;
        int fuseTicksLeft;
        double enemyHp;
        double radius, halfHeight;
        ItemDisplay display;
        Interaction box;
        HitboxTargets.WorldTarget worldTarget;
        TextDisplay hpLabel;

        TimedKeg(World world, Vector pos, double fuseSeconds, double enemyBreakHp) {
            this.world = world;
            this.pos = pos.clone();
            this.fuseTicksLeft = Math.max(1, (int) Math.round(fuseSeconds * Heroes.TICKS_PER_SECOND));
            this.enemyHp = enemyBreakHp;
        }

        Location location() { return pos.toLocation(world); }
        Vector center() { return pos.clone().add(new Vector(0, halfHeight, 0)); }

        BoundingBox hitBox() {
            return new BoundingBox(pos.getX() - radius, pos.getY(), pos.getZ() - radius,
                    pos.getX() + radius, pos.getY() + halfHeight * 2, pos.getZ() + radius);
        }

        double distanceTo(Vector p) {
            double dx = Math.max(0, Math.abs(p.getX() - pos.getX()) - radius);
            double dz = Math.max(0, Math.abs(p.getZ() - pos.getZ()) - radius);
            double dy = Math.max(0, Math.abs(p.getY() - (pos.getY() + halfHeight)) - halfHeight);
            return Math.sqrt(dx * dx + dy * dy + dz * dz);
        }

        void updateLabel() {
            if (hpLabel == null || !hpLabel.isValid()) return;
            double secs = Math.max(0.0, fuseTicksLeft / (double) Heroes.TICKS_PER_SECOND);
            NamedTextColor color = secs <= 1.2 ? NamedTextColor.RED
                    : secs <= 2.5 ? NamedTextColor.GOLD : NamedTextColor.YELLOW;
            hpLabel.text(Component.text(String.format(Locale.ROOT, "%.1fs", secs), color));
        }

        void removeEntities() {
            if (display != null && display.isValid()) display.remove();
            if (box != null) {
                GravyListener.unregister(box.getUniqueId());
                if (box.isValid()) box.remove();
            }
            if (worldTarget != null) HitboxTargets.unregister(worldTarget);
            if (hpLabel != null && hpLabel.isValid()) hpLabel.remove();
        }
    }
}
