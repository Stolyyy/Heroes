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
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.World;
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

/**
 * Speed Force (always-on passive) - like Super Smash Mobs' cow Stampede. Sprinting forward and keeping it
 * going fills his energy bar ({@code gain_per_block} per block run toward where he's looking, at most
 * {@code max_counted_speed} a tick so a dash can't fill it in one go); slowing down or turning away drains
 * it ({@code drain_per_second}).
 * <ul>
 *   <li>At {@code stage1_at}: <b>Speed Force I</b> - {@code stage1_speed} movement, and his next hit lands a
 *       little extra: {@code stage1_bonus_damage} more damage and {@code stage1_bonus_knockback} more knockback
 *       on top of it. Not really an empowered hit.</li>
 *   <li>At {@code stage2_at}: <b>Speed Force II</b> - {@code stage2_speed} movement, running afterimages,
 *       and his next hit deals {@code stage2_damage} damage and {@code stage2_knockback} knockback. The
 *       Speed Force Barrage cashes it in its own way instead (faster, with a finisher - {@link #consumeStage2}).</li>
 * </ul>
 * Landing a hit spends it (the bar empties); Infinite Mass Punch's run zaps don't. Getting hit empties it too -
 * except basic primary shots from ranged heroes (Skullfire's bullets, Shoop's lasers...), which are too spammy to count.
 */
public class Momentum extends BaseAbility {
    private static final Object KEY = new Object();
    private static final Particle.DustOptions BOLT = new Particle.DustOptions(Color.fromRGB(255, 215, 40), 1.0f);
    private static final Particle.DustOptions BOLT_RED = new Particle.DustOptions(Color.fromRGB(230, 40, 30), 0.9f);

    // Which ability last hit whom, across every hero we're fighting - so a hit can be told apart.
    private record LastHit(Ability ability, Hero attacker, long at) {}
    private static final Map<UUID, LastHit> LAST_HIT = new HashMap<>();
    private static final Set<Hero> HOOKED = Collections.newSetFromMap(new WeakHashMap<>());

    private final double minSpeed, maxCounted, forwardDot, gainPerBlock, drainPerTick;
    private final int drainDelayTicks;
    private final double stage1At, stage1Exit, stage1Speed, stage1BonusDamage, stage1BonusKnockback;
    private final double stage2At, stage2Exit, stage2Speed, stage2Damage, stage2Knockback;
    private int notRunning;
    private final boolean hitCancels, rangedPrimariesIgnored;
    private final int afterimageInterval;
    private final double boomRadius, boomKnockback;
    private final SoundEffect stage1Sound, stage2Sound, spendSound, lostSound;

    private Location last;
    private int stage;           // 0, 1, 2 - what's currently applied
    private boolean spent;       // the empowered hit landed: empty the bar next tick
    private LivingEntity bonusVictim; // Speed Force I: who gets the little extra next tick
    private int tick;
    private boolean mirror;

    public Momentum(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        minSpeed = Configs.requireDouble(this.config, "min_speed");
        maxCounted = Configs.requireDouble(this.config, "max_counted_speed");
        forwardDot = Configs.requireDouble(this.config, "forward_only");
        gainPerBlock = Configs.requireDouble(this.config, "gain_per_block");
        drainPerTick = Configs.requireDouble(this.config, "drain_per_second") / 20.0;
        drainDelayTicks = (int) Math.round(this.config.getDouble("drain_delay", 0.5) * 20);
        stage1At = Configs.requireDouble(this.config, "stage1_at");
        stage1Exit = this.config.getDouble("stage1_exit", stage1At);
        stage2Exit = this.config.getDouble("stage2_exit", this.config.getDouble("stage2_at"));
        stage1Speed = Configs.requireDouble(this.config, "stage1_speed");
        stage1BonusDamage = Configs.requireDouble(this.config, "stage1_bonus_damage");
        stage1BonusKnockback = Configs.requireDouble(this.config, "stage1_bonus_knockback");
        stage2At = Configs.requireDouble(this.config, "stage2_at");
        stage2Speed = Configs.requireDouble(this.config, "stage2_speed");
        stage2Damage = Configs.requireDouble(this.config, "stage2_damage");
        stage2Knockback = Configs.requireDouble(this.config, "stage2_knockback");
        hitCancels = this.config.getBoolean("hit_cancels", true);
        rangedPrimariesIgnored = this.config.getBoolean("ranged_primaries_dont_cancel", true);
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
        Controller c = hero.getController();
        LivingEntity self = c != null ? c.getEntity() : null;
        if (self == null || hero.isRespawning()) {
            last = null;
            return;
        }
        if (tick % 20 == 1) hookEnemies(self);
        if (spent) {
            spent = false;
            hero.getEnergy().setEnergy(0);
            // Speed Force I's little extra, landed on top of the hit that spent it (a hit can't nest in a hit).
            LivingEntity v = bonusVictim;
            bonusVictim = null;
            if (v != null && v.isValid() && !v.isDead()) {
                Vector away = v.getLocation().toVector().subtract(self.getLocation().toVector()).setY(0);
                if (away.lengthSquared() < 1.0E-6) away = self.getLocation().getDirection().setY(0);
                hit(hero, v).damage(stage1BonusDamage).knockback(stage1BonusKnockback)
                        .direction(away.lengthSquared() > 1.0E-6 ? away.normalize() : new Vector(0, 0, 1))
                        .accumulate().execute();
            }
        }

        // Fill it by running forward.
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
            m -= (float) drainPerTick; // a jump or a sharp turn doesn't cost anything - stopping does
        }
        m = Math.max(0, Math.min(hero.getEnergy().getMaxEnergy(), m));
        hero.getEnergy().setEnergy(m);

        // Stages switch on at their line but only switch off well below it, so hovering around a
        // line never flickers the stage (and its sounds) on and off.
        int want;
        if (stage == 2) want = m >= stage2Exit ? 2 : m >= stage1Exit ? 1 : 0;
        else if (stage == 1) want = m >= stage2At ? 2 : m >= stage1Exit ? 1 : 0;
        else want = m >= stage2At ? 2 : m >= stage1At ? 1 : 0;
        if (want != stage) setStage(hero, c, self, want);
        if (stage > 0) visuals(hero, self, now, running);
    }

    private void setStage(Hero hero, Controller c, LivingEntity self, int to) {
        int from = stage;
        stage = to;
        switch (to) {
            case 2 -> {
                hero.getAttributes().addSpeedMultiplier(c, KEY, stage2Speed);
                hero.getAttributes().addDamageDealtMultiplier(KEY, stage2Damage);
                hero.getAttributes().addKnockbackDealtMultiplier(KEY, stage2Knockback);
            }
            case 1 -> { // just speed: its bonus is the little extra added after the hit
                hero.getAttributes().addSpeedMultiplier(c, KEY, stage1Speed);
                hero.getAttributes().removeDamageDealtModifier(KEY);
                hero.getAttributes().removeKnockbackDealtModifier(KEY);
            }
            default -> {
                hero.getAttributes().removeSpeedModifier(c, KEY);
                hero.getAttributes().removeDamageDealtModifier(KEY);
                hero.getAttributes().removeKnockbackDealtModifier(KEY);
            }
        }
        if (to > from) {
            if (to == 2) breakThrough(hero, self);
            else stage1Sound.play(self.getLocation(), c);
            c.sendActionBar(Component.text(to == 2 ? "SPEED FORCE II" : "Speed Force I",
                    TextColor.color(to == 2 ? 0xFFD728 : 0xFFE680)).decorate(TextDecoration.BOLD));
        }
    }

    /** Hitting full speed: a sonic boom. */
    private void breakThrough(Hero hero, LivingEntity self) {
        World w = self.getWorld();
        Location mid = self.getLocation().add(0, 1, 0);
        stage2Sound.play(mid, hero.getController());
        w.spawnParticle(Particle.SONIC_BOOM, mid, 1, 0, 0, 0, 0);
        for (int i = 0; i < 24; i++) {
            double a = Math.PI * 2 * i / 24;
            w.spawnParticle(Particle.CLOUD, self.getLocation().add(Math.cos(a) * 0.6, 0.3, Math.sin(a) * 0.6), 0,
                    Math.cos(a) * 0.5, 0.02, Math.sin(a) * 0.5, 1);
        }
        if (boomKnockback > 0) {
            for (LivingEntity e : enemiesNear(self, boomRadius)) {
                hit(hero, e).knockback(boomKnockback).fromLocation(self.getLocation()).execute();
            }
        }
    }

    /** A steady trickle of lightning off him - every tick, a little, never in bursts. */
    private void visuals(Hero hero, LivingEntity self, Location now, boolean running) {
        World w = self.getWorld();
        java.util.concurrent.ThreadLocalRandom rng = java.util.concurrent.ThreadLocalRandom.current();
        if (stage == 1) {
            if (rng.nextDouble() < 0.5) w.spawnParticle(Particle.DUST, now.clone().add(0, 1.0, 0), 1, 0.25, 0.45, 0.25, 0, BOLT);
            return;
        }
        w.spawnParticle(Particle.DUST, now.clone().add(0, 1.0, 0), 1, 0.25, 0.5, 0.25, 0, BOLT);
        if (rng.nextDouble() < 0.5) w.spawnParticle(Particle.DUST, now.clone().add(0, 0.9, 0), 1, 0.2, 0.45, 0.2, 0, BOLT_RED);
        if (rng.nextDouble() < 0.35) w.spawnParticle(Particle.ELECTRIC_SPARK, now.clone().add(0, 1, 0), 1, 0.3, 0.5, 0.3, 0.05);
        if (running && tick % afterimageInterval == 0) {
            mirror = !mirror;
            Afterimage.spawn(hero, 6, mirror, 2);
        }
    }

    // ------------------------------------------------------------------ spending and losing it

    /** His empowered hit lands (ability). The bonus applied to it - it's spent next tick. */
    @Override
    public void onAbilityHit(Hero hero, Ability ability, LivingEntity victim) {
        super.onAbilityHit(hero, ability, victim);
        if (ability == this) return;
        if (ability instanceof InfiniteMassPunch punch && punch.isZapping()) return; // run zaps don't spend it
        if (ability instanceof SpeedRemnant) return; // nor do the remnant's punches and burst
        if (ability instanceof LightningBlitz blitz && blitz.isEchoHitting()) return; // or its bolts
        spend(hero, victim);
    }

    /**
     * Speed Force II cashed in by an ability that uses it its own way (the Barrage): empties it right now,
     * so its multipliers never touch that ability's hits. False if he isn't at Speed Force II.
     */
    public boolean consumeStage2(Hero hero) {
        if (stage != 2) return false;
        Controller c = hero.getController();
        LivingEntity self = c != null ? c.getEntity() : null;
        if (self == null) return false;
        hero.getEnergy().setEnergy(0);
        setStage(hero, c, self, 0);
        spent = false;
        bonusVictim = null;
        Location at = self.getLocation().add(0, 1, 0);
        spendSound.play(at, c);
        self.getWorld().spawnParticle(Particle.ELECTRIC_SPARK, at, 30, 0.4, 0.6, 0.4, 0.3);
        self.getWorld().spawnParticle(Particle.DUST, at, 16, 0.3, 0.5, 0.3, 0, BOLT);
        return true;
    }

    @Override
    public void onJabHit(Hero hero, LivingEntity victim) {
        spend(hero, victim);
    }

    private void spend(Hero hero, LivingEntity victim) {
        if (stage == 0 || spent) return;
        spent = true;
        if (stage == 1) bonusVictim = victim;
        World w = victim.getWorld();
        Location at = victim.getLocation().add(0, victim.getHeight() * 0.5, 0);
        spendSound.play(at, hero.getController());
        w.spawnParticle(Particle.ELECTRIC_SPARK, at, stage == 2 ? 40 : 15, 0.3, 0.5, 0.3, 0.4);
        w.spawnParticle(Particle.DUST, at, stage == 2 ? 20 : 8, 0.3, 0.5, 0.3, 0, BOLT);
        if (stage == 2) w.spawnParticle(Particle.FLASH, at, 1, 0, 0, 0, 0, org.bukkit.Color.WHITE);
    }

    /** Getting hit empties it - unless it's a spammy ranged primary shot. */
    @Override
    public void onDamageTaken(Hero hero, Entity source, double amount) {
        if (!hitCancels || amount <= 0) return;
        LivingEntity self = hero.getController() != null ? hero.getController().getEntity() : null;
        if (self == null) return;
        if (rangedPrimariesIgnored) {
            LastHit lh = LAST_HIT.get(self.getUniqueId());
            if (lh != null && System.currentTimeMillis() - lh.at() < 150 && isSpammyRanged(lh)) return;
        }
        if (hero.getEnergy().getCurrentEnergy() <= 0) return;
        hero.getEnergy().setEnergy(0);
        if (stage > 0) lostSound.play(self.getLocation(), hero.getController());
    }

    private static boolean isSpammyRanged(LastHit lh) {
        if (lh.ability().getType() != AbilityType.PRIMARY) return false;
        return lh.ability() instanceof RangedAbility || lh.attacker().getAttributes().getType() == HeroType.RANGED;
    }

    /** Listen on every enemy's hits, so we know which ability just hit us. */
    private void hookEnemies(LivingEntity self) {
        for (LivingEntity e : enemiesNear(self, 200)) {
            Hero h = HeroManager.getHero(e);
            if (h == null || !HOOKED.add(h)) continue;
            h.getEventBus().onAbilityHit((ability, victim) ->
                    LAST_HIT.put(victim.getUniqueId(), new LastHit(ability, h, System.currentTimeMillis())));
        }
        if (LAST_HIT.size() > 64) LAST_HIT.values().removeIf(v -> System.currentTimeMillis() - v.at() > 1000);
    }

    private List<LivingEntity> enemiesNear(LivingEntity self, double range) {
        List<LivingEntity> out = new ArrayList<>();
        double r2 = range * range;
        if (GameManager.getEntityGame(self) != null) {
            for (LivingEntity e : Targeting.enemies(self, true)) {
                if (e.getWorld().equals(self.getWorld()) && e.getLocation().distanceSquared(self.getLocation()) <= r2) out.add(e);
            }
            return out;
        }
        for (Entity e : self.getNearbyEntities(range, range, range)) {
            if (e instanceof LivingEntity le && PracticeManager.isDummy(le) && GameManager.canTarget(self, le)) out.add(le);
        }
        return out;
    }

    @Override
    public void onDeath(Hero hero) {
        super.onDeath(hero);
        last = null;
        spent = false;
        bonusVictim = null;
        notRunning = 0;
        hero.getEnergy().setEnergy(0);
        if (hero.getController() != null && stage != 0) setStage(hero, hero.getController(), hero.getController().getEntity(), 0);
        stage = 0;
    }

    @Override
    public void onOwnerLost(Hero hero) {
        super.onOwnerLost(hero);
        if (hero.getController() != null) hero.getAttributes().removeSpeedModifier(hero.getController(), KEY);
        hero.getAttributes().removeDamageDealtModifier(KEY);
        hero.getAttributes().removeKnockbackDealtModifier(KEY);
        stage = 0;
    }
}
