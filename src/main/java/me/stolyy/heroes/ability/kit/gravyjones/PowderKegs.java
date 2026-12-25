package me.stolyy.heroes.ability.kit.gravyjones;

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
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.DisplayTags;
import me.stolyy.heroes.vfx.effect.ItemDisplayBuilder;
import me.stolyy.heroes.vfx.effect.ModelRef;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import me.stolyy.heroes.vfx.effect.TextDisplayBuilder;
import me.stolyy.heroes.util.GameConfigManager;
import net.kyori.adventure.text.Component;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.block.BlockFace;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Display;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Powder Kegs (SNEAK passive). Press sneak to hurl an explosive barrel. Holds up to
 * {@code max_charges}, regaining one every {@code recharge} seconds.
 *
 * <p>A landed keg starts at 3 HP and loses 1 per second down to 1. Gravy Jones' attacks (jab,
 * Cannon, Flintlock) deal 1 damage to it and Whirlpool deals 2; at 0 HP it explodes
 * ({@code explosion_*}), damaging and launching enemies — and launching Gravy himself
 * ({@code self_launch}) for mobility. Enemies can punch kegs ({@code enemy_punch_damage}) or hit
 * them with any ability: the keg loses that hit's own damage times
 * {@code enemy_ability_damage_scale}, popping quietly at 0 HP without an explosion. Other
 * abilities need no keg-specific configuration.
 *
 * <p>Every explosion chains to every other live keg Gravy owns: a visible fuse of sparks races
 * from barrel to barrel and each one goes off {@code chain_delay_ticks} after the last, nearest
 * first.
 */
public class PowderKegs extends BaseAbility implements KegHost {
    private record Pending(Keg keg, Vector from, int dueTick) {}

    private final int maxCharges;
    private final long rechargeMs;
    private final double throwSpeed, throwLift, throwGravity;
    private final long decayMs, lifetimeMs;
    private final double explosionRadius, explosionDamage, explosionKnockback, explosionVertical;
    private final double selfLaunch, selfLaunchRadius;
    private final int chainDelayTicks;
    private final int recoveryPopTicks;
    private final double closePopRange, enemyPunchDamage, enemyAbilityDamageScale;
    private final float kegScale;
    private final double modelBottom, modelHeight, modelWidth;
    private final ModelRef kegModel;
    private final SoundEffect throwSound, landSound, explodeSound, popSound, chainSound;

    private final List<Keg> kegs = new ArrayList<>();
    private final List<Pending> chain = new ArrayList<>();
    private int charges;
    private long nextChargeAt;
    private int tick;
    private Hero owner;
    private boolean ownerLost;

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
        return true; // fuses and chains finish even if Gravy is eliminated
    }

    // --- Throwing ------------------------------------------------------------------------------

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
        Keg keg = new Keg(eye.getWorld(), spawnLoc.toVector(), Keg.State.FLYING, 3);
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
     * A keg lobbed by the Kraken's tentacles: flies from {@code from} with {@code velocity},
     * exploding on contact if {@code explodeOnContact}, otherwise landing with {@code hp} HP.
     */
    public void lob(Hero hero, Location from, Vector velocity, int hp, boolean explodeOnContact) {
        if (ownerLost || !PracticeManager.isWithinPracticeBounds(hero, from)) return;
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

    /** His keg model (the Kraken displays one in its tentacle tip while winding up a throw). */
    public ModelRef kegModel() {
        return kegModel;
    }

    /** Gravity applied per tick to flying kegs (for aiming a lob). */
    public double throwGravity() {
        return throwGravity;
    }

    private void showCharges(Controller controller) {
        StringBuilder pips = new StringBuilder();
        for (int i = 0; i < maxCharges; i++) pips.append(i < charges ? "●" : "○");
        controller.sendActionBar(GameConfigManager.getMessage(
                "ability.gravyjones.keg-charges", Map.of("pips", pips.toString())));
    }

    // --- Per tick -------------------------------------------------------------------------------

    @Override
    protected void onTick(Hero hero) {
        if (ownerLost) return;
        owner = hero;
        tick++;
        long now = System.currentTimeMillis();
        if (charges < maxCharges && now >= nextChargeAt) {
            charges++;
            nextChargeAt = now + rechargeMs;
            if (!hero.isEliminated()) {
                showCharges(hero.getController());
            }
        }

        // Snapshot iteration: a detonation that scores the winning kill calls onOwnerLost synchronously.
        for (Pending p : new ArrayList<>(chain)) {
            if (ownerLost) return;
            if (tick < p.dueTick()) continue;
            chain.remove(p);
            if (p.keg().dead) continue;
            drawFuse(p.keg().world, p.from(), p.keg().center());
            detonate(hero, p.keg());
        }

        for (Keg keg : new ArrayList<>(kegs)) {
            if (ownerLost) return;
            if (keg.dead) {
                kegs.remove(keg);
                continue;
            }
            switch (keg.state) {
                case FLYING -> tickFlying(hero, keg);
                case PLACED -> tickPlaced(hero, keg, now);
            }
            if (keg.dead) kegs.remove(keg);
        }
    }

    private void tickFlying(Hero hero, Keg keg) {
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
                detonate(hero, keg);
                return;
            }
        }
        if (keg.grounded) land(hero, keg);
        else if (keg.flightTicks > 100) pop(keg); // sailed into the void
        if (!keg.dead && keg.display != null && keg.display.isValid()) {
            keg.display.teleport(displayLocation(keg, kegScale));
        }
    }

    private void tickPlaced(Hero hero, Keg keg, long now) {
        if (now >= keg.expiresAt || !PracticeManager.isWithinPracticeBounds(hero, keg.location())) {
            pop(keg);
            return;
        }
        if (keg.hp > 1 && now >= keg.nextDecayAt) {
            keg.hp--;
            keg.nextDecayAt = now + decayMs;
            keg.updateLabel();
        }
        // Pushed off a ledge (Whirlpool) — fall until it lands again.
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
        if (tick % 6 == 0) {
            keg.world.spawnParticle(Particle.SMOKE, keg.center().toLocation(keg.world).add(0, 0.5, 0),
                    1, 0.05, 0.05, 0.05, 0.01);
        }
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
        Location at = keg.location();
        if (!PracticeManager.isWithinPracticeBounds(hero, at)) {
            pop(keg);
            return;
        }
        keg.state = Keg.State.PLACED;
        long now = System.currentTimeMillis();
        keg.nextDecayAt = now + decayMs;
        keg.expiresAt = now + lifetimeMs;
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
            @Override public boolean isTargetable() { return !keg.dead && keg.state == Keg.State.PLACED; }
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

    @Override
    public @Nullable RayHit firstKegOnRay(World world, Vector origin, Vector dir, double maxDistance) {
        RayHit best = null;
        for (Keg keg : kegs) {
            if (keg.dead || !keg.world.equals(world)) continue;
            RayTraceResult hit = keg.hitBox().expand(0.15).rayTrace(origin, dir, maxDistance);
            if (hit == null) continue;
            double along = hit.getHitPosition().distance(origin);
            if (best == null || along < best.distance()) best = new RayHit(keg, along);
        }
        return best;
    }

    // --- Damage ---------------------------------------------------------------------------------

    private boolean onPunched(Keg keg, Player puncher) {
        if (keg.dead || keg.state != Keg.State.PLACED || owner == null || ownerLost) return false;
        if (!keg.world.equals(puncher.getWorld())) return false;
        Controller ownerController = owner.getController();
        UUID ownerId = ownerController != null ? ownerController.getUniqueId() : null;
        if (ownerId != null && puncher.getUniqueId().equals(ownerId)) {
            damageKeg(owner, keg, 1);
            return true;
        }
        if (!isEnemyOfOwner(puncher, keg.world)) {
            return false; // teammates and bystanders can't touch it
        }
        enemyDamage(keg, enemyPunchDamage);
        return true;
    }

    /** An enemy ability's hitbox reached this keg: it loses that hit's damage, scaled by the keg's own key. */
    private void onEnemyAbilityHit(Keg keg, LivingEntity caster, double abilityDamage) {
        double amount = abilityDamage * enemyAbilityDamageScale;
        if (keg.dead || keg.state != Keg.State.PLACED || ownerLost || amount <= 0) return;
        if (!isEnemyOfOwner(caster, keg.world)) return;
        enemyDamage(keg, amount);
    }

    /**
     * Checks hostility by game and team color (using {@link Game#combatColor}) rather than
     * {@link GameManager#canTarget}, so enemies can still destroy placed kegs while Gravy Jones is
     * respawning or eliminated.
     */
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
        if (actorTeam == ownerTeam) {
            return actorGame.friendlyFire(actor.getUniqueId());
        }
        return true;
    }

    /** Enemy damage to a keg on the ground: accumulates chip, popping quietly at 0 HP. */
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

    /**
     * A Cannon or Flintlock hit. A flying keg detonates immediately (and chains) for
     * {@code airDamage} (or full blast if negative); a placed keg loses {@code amount} HP.
     * Shooting a flying keg immediately after throwing ({@code recovery_pop_ticks}) or right next
     * to Gravy ({@code close_pop_range}) turns it into a zero-damage barrel jump.
     */
    @Override
    public void shootKeg(Hero hero, Object kegObj, int amount, double airDamage) {
        if (kegObj instanceof Keg keg) {
            shootKeg(hero, keg, amount, airDamage);
        }
    }

    void shootKeg(Hero hero, Keg keg, int amount, double airDamage) {
        if (keg.dead || ownerLost) return;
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

    /** Gravy Jones' own damage to a placed keg: at 0 HP it explodes and starts the chain. */
    void damageKeg(Hero hero, Keg keg, int amount) {
        if (keg.dead || keg.state == Keg.State.FLYING || ownerLost) return;
        keg.hp -= amount;
        if (keg.hp <= 0) explode(hero, keg);
        else keg.updateLabel();
    }

    /** Damages every placed keg whose centre is within {@code radius} of {@code center}. */
    @Override
    public void damageKegsNear(Hero hero, Location center, double radius, int amount) {
        for (Keg keg : new ArrayList<>(kegs)) {
            if (ownerLost) return;
            if (!keg.dead && keg.state == Keg.State.PLACED && keg.world.equals(center.getWorld())
                    && keg.center().distance(center.toVector()) <= radius) {
                damageKeg(hero, keg, amount);
            }
        }
    }

    /** The nearest live keg (flying ones included) within {@code radius} of {@code point}, or null. */
    @Override
    public @Nullable Keg kegNear(World world, Vector point, double radius) {
        Keg best = null;
        double bestD = Double.MAX_VALUE;
        for (Keg keg : kegs) {
            if (keg.dead || !keg.world.equals(world)) continue;
            double d = keg.distanceTo(point);
            if (d <= radius && d < bestD) {
                bestD = d;
                best = keg;
            }
        }
        return best;
    }

    /** Slides placed kegs within {@code radius} toward {@code center} by up to {@code step} blocks (Whirlpool). */
    @Override
    public void pullKegs(Location center, double radius, double step) {
        Vector c = center.toVector();
        for (Keg keg : new ArrayList<>(kegs)) {
            if (keg.dead || keg.state != Keg.State.PLACED || !keg.world.equals(center.getWorld())) continue;
            Vector to = c.clone().subtract(keg.pos).setY(0);
            double d = to.length();
            if (d > radius || d < 0.3) continue;
            Vector next = keg.pos.clone().add(to.multiply(Math.min(step, d - 0.3) / d));
            if (!keg.world.getBlockAt(next.getBlockX(), (int) Math.floor(next.getY() + 0.1), next.getBlockZ()).isPassable()) continue;
            if (owner != null && !PracticeManager.isWithinPracticeBounds(owner, next.toLocation(keg.world))) continue;
            keg.pos = next;
        }
    }

    // --- Explosions -----------------------------------------------------------------------------

    /** Detonates {@code keg} now and lights the fuse to every other live keg, nearest first. */
    void explode(Hero hero, Keg keg) {
        explode(hero, keg, explosionDamage);
    }

    /** As {@link #explode(Hero, Keg)}, with this first keg's blast doing {@code firstDamage} (0 = hurts nobody). */
    void explode(Hero hero, Keg keg, double firstDamage) {
        if (keg.dead || ownerLost) return;
        List<Keg> rest = new ArrayList<>();
        for (Keg k : kegs) {
            if (k != keg && !k.dead && !queued(k)) rest.add(k);
        }
        Vector from = keg.center();
        detonate(hero, keg, firstDamage);
        // detonate() may have scored the winning kill and synchronously triggered onOwnerLost().
        if (ownerLost) return;
        int due = tick;
        while (!rest.isEmpty()) {
            Vector f = from;
            Keg next = rest.stream().min(Comparator.comparingDouble(k -> k.center().distanceSquared(f))).orElseThrow();
            rest.remove(next);
            if (next.dead) continue;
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
        // Barrel jump: Gravy's own blasts launch him (no damage), only while alive and active.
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

    /** Breaks a keg quietly — no explosion. */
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
        ownerLost = true;
        for (Keg keg : new ArrayList<>(kegs)) {
            keg.dead = true;
            keg.removeEntities();
        }
        kegs.clear();
        chain.clear();
    }
}
