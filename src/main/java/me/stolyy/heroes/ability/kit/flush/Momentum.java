package me.stolyy.heroes.ability.kit.flush;

import me.stolyy.heroes.ability.Ability;
import me.stolyy.heroes.ability.AbilityType;
import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.ability.template.RangedAbility;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.game.GameManager;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.HeroManager;
import me.stolyy.heroes.hero.HeroType;
import me.stolyy.heroes.physics.Targeting;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.util.GameConfigManager;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.ParticleBuilder;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Speed Force (always-on TICK passive). Sprinting forward builds energy ({@code gain_per_block} per
 * block run toward look direction, capped at {@code max_counted_speed} per tick so dashes cannot
 * fill it in one burst); slowing down or turning away drains it after {@code drain_delay}.
 * <ul>
 *   <li>At {@code stage1_at}: <b>Speed Force I</b> — {@code stage1_speed} movement, and the next
 *       hit deals {@code stage1_damage}× damage and {@code stage1_knockback}× knockback folded
 *       directly into that hit.</li>
 *   <li>At {@code stage2_at}: <b>Speed Force II</b> — {@code stage2_speed} movement, running
 *       afterimages, and the next hit deals {@code stage2_damage}× damage and
 *       {@code stage2_knockback}× knockback (or Speed Force Barrage cashes it in via
 *       {@link #consumeStage2}).</li>
 * </ul>
 * Landing a hit spends the stage immediately; taking damage cancels it unless the hit is a ranged
 * primary shot and {@code ranged_primaries_dont_cancel} is enabled.
 */
public class Momentum extends BaseAbility {
    private static final Object KEY = new Object();

    private static final ParticleBuilder STAGE1_DUST = ParticleBuilder.of(Particle.DUST)
            .color(Color.fromRGB(255, 215, 40), 1.0f).count(1).offset(0.25, 0.45, 0.25);
    private static final ParticleBuilder STAGE2_DUST_GOLD = ParticleBuilder.of(Particle.DUST)
            .color(Color.fromRGB(255, 215, 40), 1.0f).count(1).offset(0.25, 0.5, 0.25);
    private static final ParticleBuilder STAGE2_DUST_RED = ParticleBuilder.of(Particle.DUST)
            .color(Color.fromRGB(230, 40, 30), 0.9f).count(1).offset(0.2, 0.45, 0.2);
    private static final ParticleBuilder STAGE2_SPARK = ParticleBuilder.of(Particle.ELECTRIC_SPARK)
            .count(1).offset(0.3, 0.5, 0.3).extra(0.05);
    private static final ParticleBuilder SONIC_BOOM = ParticleBuilder.of(Particle.SONIC_BOOM).count(1);
    private static final ParticleBuilder CLOUD_RING = ParticleBuilder.of(Particle.CLOUD).directional().extra(1.0);
    private static final ParticleBuilder CONSUME_SPARKS = ParticleBuilder.of(Particle.ELECTRIC_SPARK)
            .count(30).offset(0.4, 0.6, 0.4).extra(0.3);
    private static final ParticleBuilder CONSUME_DUST = ParticleBuilder.of(Particle.DUST)
            .color(Color.fromRGB(255, 215, 40), 1.0f).count(16).offset(0.3, 0.5, 0.3);
    private static final ParticleBuilder SPEND1_SPARKS = ParticleBuilder.of(Particle.ELECTRIC_SPARK)
            .count(15).offset(0.3, 0.5, 0.3).extra(0.4);
    private static final ParticleBuilder SPEND1_DUST = ParticleBuilder.of(Particle.DUST)
            .color(Color.fromRGB(255, 215, 40), 1.0f).count(8).offset(0.3, 0.5, 0.3);
    private static final ParticleBuilder SPEND2_SPARKS = ParticleBuilder.of(Particle.ELECTRIC_SPARK)
            .count(40).offset(0.3, 0.5, 0.3).extra(0.4);
    private static final ParticleBuilder SPEND2_DUST = ParticleBuilder.of(Particle.DUST)
            .color(Color.fromRGB(255, 215, 40), 1.0f).count(20).offset(0.3, 0.5, 0.3);

    // Same-tick marker set by an enemy's BaseAbility.hit() right before Interactions.execute(),
    // then immediately consumed in onDamageTaken. Holds only primitives/UUID (no Hero/Ability refs).
    private record PendingAbilityHit(UUID attackerId, int tick, boolean rangedPrimary) {}
    private static final Map<UUID, PendingAbilityHit> PENDING_ABILITY_HIT = new HashMap<>();
    private static final Set<Hero> HOOKED = Collections.newSetFromMap(new WeakHashMap<>());

    private final double minSpeed;
    private final double maxCounted;
    private final double forwardDot;
    private final double gainPerBlock;
    private final double drainPerTick;
    private final int drainDelayTicks;
    private final double stage1At;
    private final double stage1Exit;
    private final double stage1Speed;
    private final double stage1Damage;
    private final double stage1Knockback;
    private final double stage2At;
    private final double stage2Exit;
    private final double stage2Speed;
    private final double stage2Damage;
    private final double stage2Knockback;
    private final boolean hitCancels;
    private final boolean rangedPrimariesIgnored;
    private final int afterimageInterval;
    private final double boomRadius;
    private final double boomKnockback;
    private final SoundEffect stage1Sound;
    private final SoundEffect stage2Sound;
    private final SoundEffect spendSound;
    private final SoundEffect lostSound;

    private Location last;
    private int stage; // 0, 1, 2
    // Set when onAbilityHit spends a stage: BaseAbility.hit() fires onAbilityHit immediately BEFORE
    // Interactions.execute(), so combat multipliers stay attached for that single in-flight hit and
    // are stripped on the next ability hit, consumeStage2, jab, cancel, or same-tick onTick.
    private boolean pendingCombatClear;
    private int notRunning;
    private int tick;
    private boolean mirror;

    public Momentum(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        minSpeed = Configs.requireDouble(this.config, "min_speed");
        maxCounted = Configs.requireDouble(this.config, "max_counted_speed");
        forwardDot = Configs.requireDouble(this.config, "forward_only");
        gainPerBlock = Configs.requireDouble(this.config, "gain_per_block");
        drainPerTick = Configs.requireDouble(this.config, "drain_per_second") / 20.0;
        drainDelayTicks = (int) Math.round(Configs.requireDouble(this.config, "drain_delay") * 20);
        stage1At = Configs.requireDouble(this.config, "stage1_at");
        stage1Exit = Configs.requireDouble(this.config, "stage1_exit");
        stage1Speed = Configs.requireDouble(this.config, "stage1_speed");
        stage1Damage = Configs.requireDouble(this.config, "stage1_damage");
        stage1Knockback = Configs.requireDouble(this.config, "stage1_knockback");
        stage2At = Configs.requireDouble(this.config, "stage2_at");
        stage2Exit = Configs.requireDouble(this.config, "stage2_exit");
        stage2Speed = Configs.requireDouble(this.config, "stage2_speed");
        stage2Damage = Configs.requireDouble(this.config, "stage2_damage");
        stage2Knockback = Configs.requireDouble(this.config, "stage2_knockback");
        hitCancels = Configs.requireBoolean(this.config, "hit_cancels");
        rangedPrimariesIgnored = Configs.requireBoolean(this.config, "ranged_primaries_dont_cancel");
        afterimageInterval = Math.max(1, Configs.requireInt(this.config, "afterimage_interval"));
        boomRadius = Configs.requireDouble(this.config, "boom_radius");
        boomKnockback = Configs.requireDouble(this.config, "boom_knockback");
        stage1Sound = SoundEffect.optional(this.config, "visuals.stage1_sound");
        stage2Sound = SoundEffect.optional(this.config, "visuals.stage2_sound");
        spendSound = SoundEffect.optional(this.config, "visuals.spend_sound");
        lostSound = SoundEffect.optional(this.config, "visuals.lost_sound");
    }

    @Override
    public void perform(Hero hero) {}

    public int stage() { return stage; }

    @Override
    protected void onTick(Hero hero) {
        tick++;
        clearPendingCombat(hero);
        Controller c = hero.getController();
        LivingEntity self = c.getEntity();
        if (hero.isRespawning()) {
            last = null;
            return;
        }
        if (tick % 20 == 1) hookEnemies(hero, self);

        // Fill by running forward.
        Location now = self.getLocation();
        double gain = 0;
        boolean running = false;
        if (last != null && last.getWorld().equals(now.getWorld())) {
            Vector move = now.toVector().subtract(last.toVector()).setY(0);
            double speed = move.length();
            if (speed >= minSpeed && speed <= 4.0) {
                Vector look = now.getDirection().setY(0);
                double dot = look.lengthSquared() > 1.0E-6 ? move.clone().normalize().dot(look.normalize()) : 0;
                if (dot >= forwardDot) {
                    running = true;
                    gain = Math.min(speed, maxCounted) * gainPerBlock;
                }
            }
        }
        last = now;
        float m = hero.getEnergy().getCurrentEnergy();
        if (running) {
            notRunning = 0;
            m += (float) gain;
        } else if (++notRunning > drainDelayTicks) {
            m -= (float) drainPerTick;
        }
        m = Math.max(0, Math.min(hero.getEnergy().getMaxEnergy(), m));
        hero.getEnergy().setEnergy(m);

        // Hysteresis prevents flickering stages (and re-playing sounds) near thresholds.
        int want;
        if (stage == 2) want = m >= stage2Exit ? 2 : m >= stage1Exit ? 1 : 0;
        else if (stage == 1) want = m >= stage2At ? 2 : m >= stage1Exit ? 1 : 0;
        else want = m >= stage2At ? 2 : m >= stage1At ? 1 : 0;
        if (want != stage) setStage(hero, c, self, want);
        if (stage > 0) visuals(hero, now, running);
    }

    private void setStage(Hero hero, Controller c, LivingEntity self, int to) {
        int from = stage;
        stage = to;
        pendingCombatClear = false;
        switch (to) {
            case 2 -> {
                hero.getAttributes().addSpeedMultiplier(c, KEY, stage2Speed);
                hero.getAttributes().addDamageDealtMultiplier(KEY, stage2Damage);
                hero.getAttributes().addKnockbackDealtMultiplier(KEY, stage2Knockback);
            }
            case 1 -> {
                hero.getAttributes().addSpeedMultiplier(c, KEY, stage1Speed);
                hero.getAttributes().addDamageDealtMultiplier(KEY, stage1Damage);
                hero.getAttributes().addKnockbackDealtMultiplier(KEY, stage1Knockback);
            }
            default -> {
                hero.getAttributes().removeSpeedModifier(c, KEY);
                hero.getAttributes().removeDamageDealtModifier(KEY);
                hero.getAttributes().removeKnockbackDealtModifier(KEY);
            }
        }
        if (to > from && self != null) {
            if (to == 2) breakThrough(hero, self);
            else stage1Sound.play(self.getLocation(), c);
            c.sendActionBar(Component.text(GameConfigManager.getMessageString(
                            to == 2 ? "ability.flush.speed-force-2" : "ability.flush.speed-force-1"),
                    TextColor.color(to == 2 ? 0xFFD728 : 0xFFE680)).decorate(TextDecoration.BOLD));
        }
    }

    private void clearPendingCombat(Hero hero) {
        if (!pendingCombatClear) return;
        pendingCombatClear = false;
        if (stage == 0) {
            hero.getAttributes().removeDamageDealtModifier(KEY);
            hero.getAttributes().removeKnockbackDealtModifier(KEY);
        }
    }

    /** Hitting full speed: a sonic boom. */
    private void breakThrough(Hero hero, LivingEntity self) {
        Location mid = self.getLocation().add(0, 1, 0);
        stage2Sound.play(mid, hero.getController());
        SONIC_BOOM.spawn(mid);
        for (int i = 0; i < 24; i++) {
            double a = Math.PI * 2 * i / 24;
            CLOUD_RING.spawn(
                    self.getLocation().add(Math.cos(a) * 0.6, 0.3, Math.sin(a) * 0.6),
                    new Vector(Math.cos(a) * 0.5, 0.02, Math.sin(a) * 0.5));
        }
        if (boomKnockback > 0) {
            for (LivingEntity e : enemiesNear(hero, self, boomRadius)) {
                hit(hero, e).knockback(boomKnockback).fromLocation(self.getLocation()).execute();
            }
        }
    }

    /** Steady trickle of lightning while Speed Force is active. */
    private void visuals(Hero hero, Location now, boolean running) {
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        if (stage == 1) {
            if (rng.nextDouble() < 0.5) STAGE1_DUST.spawn(now.clone().add(0, 1.0, 0));
            return;
        }
        STAGE2_DUST_GOLD.spawn(now.clone().add(0, 1.0, 0));
        if (rng.nextDouble() < 0.5) STAGE2_DUST_RED.spawn(now.clone().add(0, 0.9, 0));
        if (rng.nextDouble() < 0.35) STAGE2_SPARK.spawn(now.clone().add(0, 1.0, 0));
        if (running && tick % afterimageInterval == 0) {
            mirror = !mirror;
            Afterimage.spawn(hero, 6, mirror, 2);
        }
    }

    // ------------------------------------------------------------------ spending and losing it

    @Override
    public void onAbilityHit(Hero hero, Ability ability, LivingEntity victim) {
        super.onAbilityHit(hero, ability, victim);
        if (ability == this) return;
        // Strip modifiers from an earlier hit in the same tick before a second victim resolves.
        clearPendingCombat(hero);
        if (ability instanceof LightningBlitz blitz && blitz.isEchoHitting()) return;
        spendOnHit(hero, victim, true);
    }

    @Override
    public void onJabHit(Hero hero, LivingEntity victim) {
        // Jab runs Interactions.execute() before firing onJabHit, so clear modifiers immediately.
        clearPendingCombat(hero);
        spendOnHit(hero, victim, false);
    }

    /**
     * Speed Force II cashed in by an ability that uses it its own way (Speed Force Barrage):
     * empties it immediately so its multipliers never touch that ability's hits.
     */
    public boolean consumeStage2(Hero hero) {
        clearPendingCombat(hero);
        if (stage != 2) return false;
        Controller c = hero.getController();
        LivingEntity self = c.getEntity();
        hero.getEnergy().setEnergy(0);
        setStage(hero, c, self, 0);
        Location at = self.getLocation().add(0, 1, 0);
        spendSound.play(at, c);
        CONSUME_SPARKS.spawn(at);
        CONSUME_DUST.spawn(at);
        return true;
    }

    private void spendOnHit(Hero hero, LivingEntity victim, boolean deferCombatClear) {
        if (stage == 0) return;
        int spentStage = stage;
        stage = 0;
        hero.getEnergy().setEnergy(0);
        Controller c = hero.getController();
        if (c != null) {
            hero.getAttributes().removeSpeedModifier(c, KEY);
        }
        if (deferCombatClear) {
            // BaseAbility.hit() fires onAbilityHit immediately before InteractionBuilder.execute():
            // keep damage/KB multipliers for this single hit, cleared on any next hit or same-tick onTick.
            pendingCombatClear = true;
        } else {
            pendingCombatClear = false;
            hero.getAttributes().removeDamageDealtModifier(KEY);
            hero.getAttributes().removeKnockbackDealtModifier(KEY);
        }

        Location at = victim.getLocation().add(0, victim.getHeight() * 0.5, 0);
        spendSound.play(at, c);
        if (spentStage == 2) {
            SPEND2_SPARKS.spawn(at);
            SPEND2_DUST.spawn(at);
            at.getWorld().spawnParticle(Particle.FLASH, at, 1, 0, 0, 0, 0, Color.WHITE);
        } else {
            SPEND1_SPARKS.spawn(at);
            SPEND1_DUST.spawn(at);
        }
    }

    /** Getting hit cancels Speed Force immediately — except ranged primary shots when configured. */
    @Override
    public void onDamageTaken(Hero hero, Entity source, double amount) {
        if (!hitCancels || amount <= 0) return;
        Controller c = hero.getController();
        LivingEntity self = c != null ? c.getEntity() : null;
        if (self == null) return;

        PendingAbilityHit pending = PENDING_ABILITY_HIT.remove(self.getUniqueId());
        if (rangedPrimariesIgnored
                && pending != null
                && pending.rangedPrimary()
                && pending.tick() == Bukkit.getCurrentTick()
                && source != null
                && pending.attackerId().equals(source.getUniqueId())) {
            return;
        }
        clearPendingCombat(hero);
        if (hero.getEnergy().getCurrentEnergy() <= 0 && stage == 0) return;
        hero.getEnergy().setEnergy(0);
        if (stage > 0) {
            lostSound.play(self.getLocation(), c);
            setStage(hero, c, self, 0);
        }
    }

    /** Tags incoming enemy ability hits on the exact tick they fire so ranged primaries are recognized. */
    private void hookEnemies(Hero hero, LivingEntity self) {
        int currentTick = Bukkit.getCurrentTick();
        PENDING_ABILITY_HIT.values().removeIf(entry -> currentTick - entry.tick() > 20);
        for (LivingEntity e : enemiesNear(hero, self, 200)) {
            Hero enemyHero = HeroManager.getHero(e);
            if (enemyHero == null || !HOOKED.add(enemyHero)) continue;
            UUID attackerId = e.getUniqueId();
            boolean heroIsRanged = enemyHero.getAttributes().getType() == HeroType.RANGED;
            enemyHero.getEventBus().onAbilityHit((ability, victim) -> {
                boolean rangedPrimary = ability.getType() == AbilityType.PRIMARY
                        && (ability instanceof RangedAbility || heroIsRanged);
                PENDING_ABILITY_HIT.put(victim.getUniqueId(),
                        new PendingAbilityHit(attackerId, Bukkit.getCurrentTick(), rangedPrimary));
            });
        }
    }

    private List<LivingEntity> enemiesNear(Hero hero, LivingEntity self, double range) {
        List<LivingEntity> out = new ArrayList<>();
        double r2 = range * range;
        List<LivingEntity> candidates;
        if (GameManager.getEntityGame(self) != null) {
            candidates = Targeting.enemies(self, true);
        } else if (PracticeManager.practiceArenaOf(hero) != null) {
            candidates = PracticeManager.enemiesFor(self);
        } else {
            return out;
        }
        for (LivingEntity e : candidates) {
            if (e.getWorld().equals(self.getWorld()) && e.getLocation().distanceSquared(self.getLocation()) <= r2) {
                out.add(e);
            }
        }
        return out;
    }

    @Override
    public void onDeath(Hero hero) {
        super.onDeath(hero);
        last = null;
        pendingCombatClear = false;
        notRunning = 0;
        hero.getEnergy().setEnergy(0);
        if (hero.getController() != null) {
            setStage(hero, hero.getController(), hero.getController().getEntity(), 0);
        } else {
            stage = 0;
            hero.getAttributes().removeDamageDealtModifier(KEY);
            hero.getAttributes().removeKnockbackDealtModifier(KEY);
        }
    }

    @Override
    public void onOwnerLost(Hero hero) {
        super.onOwnerLost(hero);
        last = null;
        pendingCombatClear = false;
        notRunning = 0;
        stage = 0;
        Controller c = hero.getController();
        if (c != null) {
            if (c.getUniqueId() != null) PENDING_ABILITY_HIT.remove(c.getUniqueId());
            hero.getAttributes().removeSpeedModifier(c, KEY);
        }
        hero.getAttributes().removeDamageDealtModifier(KEY);
        hero.getAttributes().removeKnockbackDealtModifier(KEY);
        Afterimage.clearFor(hero);
    }
}
