package me.stolyy.heroes.ability.kit.flush;

import me.stolyy.heroes.ability.Ability;
import me.stolyy.heroes.ability.Cooldown;
import me.stolyy.heroes.ability.kit.KitStatus;
import me.stolyy.heroes.ability.template.ActiveAbility;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.game.GameManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.HeroManager;
import me.stolyy.heroes.hero.mechanics.StatusEffects;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.physics.Interactions;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Flash Time (SMASH). For {@code active_duration} the world drops into slow motion for every enemy within
 * {@code radius} of him: they move at {@code slow_speed} of their speed, fall at {@code slow_gravity} gravity, can't
 * double jump, and their abilities recharge {@code slow_cooldown_multiplier}x slower. He moves at
 * x{@code self_speed}, leaving afterimages. Every hit he lands on them meanwhile is stored instead - no damage, no
 * knockback, just frozen sparks - and when time snaps back they all land at once: every hit's damage (each as the
 * hit it was), and all their knockback added up into one launch, x{@code release_knockback_multiplier} (at most
 * {@code max_release_knockback}), plus {@code release_lift} up. Time snaps back early if he's knocked out.
 */
public class FlashTime extends ActiveAbility implements Interactions.HitInterceptor {
    private static final Particle.DustOptions GOLD = new Particle.DustOptions(Color.fromRGB(255, 205, 40), 1.2f);

    private final Object slowKey = new Object();
    private final double radius, slowSpeed, slowGravity, slowCooldownMult, selfSpeed;
    private final double releaseKbMult, maxReleaseKb, releaseLift;
    private final SoundEffect storeSound, releaseSound;

    private final Map<UUID, LivingEntity> slowed = new HashMap<>();
    private final Map<UUID, List<Interactions.InteractionBuilder>> stored = new HashMap<>();
    private @Nullable LivingEntity self;
    private int age, storedCount;

    public FlashTime(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.radius = Configs.requireDouble(this.config, "radius");
        this.slowSpeed = Configs.requireDouble(this.config, "slow_speed");
        this.slowGravity = Configs.requireDouble(this.config, "slow_gravity");
        this.slowCooldownMult = Configs.requireDouble(this.config, "slow_cooldown_multiplier");
        this.selfSpeed = Configs.requireDouble(this.config, "self_speed");
        this.releaseKbMult = Configs.requireDouble(this.config, "release_knockback_multiplier");
        this.maxReleaseKb = Configs.requireDouble(this.config, "max_release_knockback");
        this.releaseLift = Configs.requireDouble(this.config, "release_lift");
        this.storeSound = SoundEffect.optional(this.config, "visuals.store_sound");
        this.releaseSound = SoundEffect.optional(this.config, "visuals.release_sound");
    }

    @Override
    protected void onActivate(Hero hero) {
        Controller c = hero.getController();
        self = c.getEntity();
        slowed.clear();
        stored.clear();
        age = 0;
        storedCount = 0;
        for (LivingEntity e : Hitbox.sphere(c.getLocation(), radius).exclude(self).excludeTeammates(self).get()) {
            if (e.isValid() && !e.isDead() && GameManager.canTarget(self, e)) slow(hero, e);
        }
        hero.getAttributes().addSpeedMultiplier(c, slowKey, selfSpeed);
        Interactions.addInterceptor(this);
        c.sendTitle(Component.empty(), Component.text("FLASH TIME", NamedTextColor.GOLD).decorate(TextDecoration.BOLD), 2, 16, 6);
    }

    /** Into slow motion. */
    private void slow(Hero flush, LivingEntity e) {
        slowed.put(e.getUniqueId(), e);
        Hero h = HeroManager.getHero(e.getUniqueId());
        if (h != null && h.getController() != null) {
            Controller hc = h.getController();
            h.getAttributes().addSpeedMultiplier(hc, slowKey, slowSpeed);
            h.getAttributes().addGravityMultiplier(hc, slowKey, slowGravity);
            for (Ability a : h.getAbilities()) {
                Cooldown cd = a.getCooldownObject();
                if (cd != null) cd.addDurationMultiplier(slowKey, slowCooldownMult);
            }
            StatusEffects.applyTo(e, KitStatus.timed("root", activeDuration / 1000.0 + 0.1), slowKey, flush, null); // no double jumps
            hc.sendTitle(Component.empty(), Component.text("Flash Time - time's slowed down", NamedTextColor.GOLD), 2, (int) (activeDuration / 50), 6);
        } else {
            e.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, (int) (activeDuration / 50) + 5, 3, false, false, false));
        }
    }

    /** Back to normal speed. */
    private void unslow(LivingEntity e) {
        Hero h = HeroManager.getHero(e.getUniqueId());
        if (h != null && h.getController() != null) {
            Controller hc = h.getController();
            h.getAttributes().removeSpeedModifier(hc, slowKey);
            h.getAttributes().removeGravityModifier(hc, slowKey);
            for (Ability a : h.getAbilities()) {
                Cooldown cd = a.getCooldownObject();
                if (cd != null) cd.removeDurationModifier(slowKey);
            }
        } else {
            e.removePotionEffect(PotionEffectType.SLOWNESS);
        }
    }

    /** His hits on anyone in slow motion are stored, not dealt. */
    @Override
    public boolean intercept(Interactions.InteractionBuilder hit) {
        LivingEntity me = self;
        if (!isActive() || me == null || !hit.attacker().getUniqueId().equals(me.getUniqueId())) return false;
        UUID id = hit.victim().getUniqueId();
        if (!slowed.containsKey(id)) return false;
        stored.computeIfAbsent(id, k -> new ArrayList<>()).add(hit);
        storedCount++;
        LivingEntity v = hit.victim();
        Location at = v.getLocation().add(0, v.getHeight() * 0.5, 0);
        at.getWorld().spawnParticle(Particle.ELECTRIC_SPARK, at, 6, 0.3, 0.4, 0.3, 0.0); // frozen in the air
        at.getWorld().spawnParticle(Particle.DUST, at, 3, 0.3, 0.4, 0.3, 0, GOLD);
        storeSound.play(at);
        return true;
    }

    @Override
    protected void onActiveTick(Hero hero) {
        Controller c = hero.getController();
        if (c == null || c.getEntity() == null) return;
        age++;
        if (age % 3 == 0 && c.getVelocity().clone().setY(0).lengthSquared() > 0.01) Afterimage.spawn(hero, 10, age % 6 == 0, 0);
        if (age % 4 == 0) {
            for (LivingEntity e : slowed.values()) {
                if (!e.isValid()) continue;
                Location at = e.getLocation().add(0, e.getHeight() * 0.5, 0);
                e.getWorld().spawnParticle(Particle.DUST, at, 2, 0.4, 0.6, 0.4, 0, GOLD);
            }
        }
        c.sendActionBar(Component.text("Stored: " + storedCount + (storedCount == 1 ? " hit" : " hits"), NamedTextColor.GOLD));
    }

    @Override
    protected void onDeactivate(Hero hero) {
        Interactions.removeInterceptor(this);
        Controller c = hero.getController();
        if (c != null) hero.getAttributes().removeSpeedModifier(c, slowKey);
        for (LivingEntity e : slowed.values()) unslow(e);
        StatusEffects.removeAllFrom(slowKey);
        release();
        slowed.clear();
        stored.clear();
        self = null;
    }

    /** Time snaps back: everything he stored lands at once. */
    private void release() {
        LivingEntity me = self;
        if (me == null) return;
        boolean any = false;
        for (List<Interactions.InteractionBuilder> hits : stored.values()) {
            if (hits.isEmpty()) continue;
            LivingEntity v = hits.get(0).victim();
            if (!v.isValid() || v.isDead()) continue;
            Vector push = new Vector();
            double kbTotal = 0, liftTotal = 0;
            for (Interactions.InteractionBuilder h : hits) {
                double kb = Math.abs(h.knockbackAmount());
                Vector d = h.resolvedDirection();
                if (d != null && d.lengthSquared() > 1.0E-9) push.add(d.clone().normalize().multiply(kb));
                kbTotal += kb;
                liftTotal += Math.max(0, h.verticalKnockbackAmount());
                h.knockback(0).verticalKnockback(0).land(); // the damage, as the hit it was
            }
            if (!v.isValid() || v.isDead()) continue;
            Vector dir = push.lengthSquared() > 1.0E-9 ? push.normalize()
                    : v.getLocation().toVector().subtract(me.getLocation().toVector()).setY(0);
            if (dir.lengthSquared() < 1.0E-9) dir = new Vector(0, 0, 1);
            dir.normalize();
            double kb = Math.min(maxReleaseKb, kbTotal * releaseKbMult);
            double lift = releaseLift + Math.min(maxReleaseKb * 0.4, liftTotal * releaseKbMult);
            Interactions.on(me, v).knockback(kb).verticalKnockback(lift).direction(dir).land();
            Location at = v.getLocation().add(0, v.getHeight() * 0.5, 0);
            World w = at.getWorld();
            w.spawnParticle(Particle.FLASH, at, 1, 0, 0, 0, 0, Color.WHITE);
            w.spawnParticle(Particle.ELECTRIC_SPARK, at, 40, 0.5, 0.7, 0.5, 0.5);
            w.spawnParticle(Particle.DUST, at, 20, 0.5, 0.7, 0.5, 0, GOLD);
            releaseSound.play(at);
            any = true;
        }
        if (!any) releaseSound.play(me.getLocation());
    }
}
