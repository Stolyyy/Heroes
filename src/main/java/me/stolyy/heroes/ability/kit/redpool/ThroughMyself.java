package me.stolyy.heroes.ability.kit.redpool;

import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.ItemDisplayBuilder;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.Vector;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Through Oneself (SECONDARY katanas form). Stabs a katana through Redpool's own gut and out his
 * back, costing {@code self_damage} (never below 1 HP) to deal heavy damage and knockback to
 * enemies behind him. If any hit connects, his healing factor restores {@code heal} HP over
 * {@code heal_time} seconds.
 */
public class ThroughMyself extends BaseAbility {
    private final double range;
    private final double width;
    private final double closeRadius;
    private final double selfDamage;
    private final double heal;
    private final double verticalKnockback;
    private final int healTicks;
    private final SoundEffect stabSound;
    private final SoundEffect hitSound;
    private final SoundEffect missSound;

    private double healLeft;
    private double healPerTick;

    public ThroughMyself(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.range = Configs.requireDouble(this.config, "range");
        this.width = Configs.requireDouble(this.config, "width");
        this.closeRadius = Configs.requireDouble(this.config, "close_radius");
        this.selfDamage = Configs.requireDouble(this.config, "self_damage");
        this.heal = Configs.requireDouble(this.config, "heal");
        this.healTicks = Math.max(1, (int) Math.round(Configs.requireDouble(this.config, "heal_time") * 20));
        this.verticalKnockback = Configs.requireDouble(this.config, "vertical_knockback");
        this.stabSound = SoundEffect.optional(this.config, "visuals.stab_sound");
        this.hitSound = SoundEffect.optional(this.config, "visuals.hit_sound");
        this.missSound = SoundEffect.optional(this.config, "visuals.miss_sound");
    }

    @Override
    protected boolean canUse(Hero hero) {
        Controller c = hero.getController();
        return c != null && c.getEntity() != null && !NotDeadYet.isHeadless(hero);
    }

    @Override
    public void perform(Hero hero) {
        Controller c = hero.getController();
        LivingEntity me = c != null ? c.getEntity() : null;
        if (me == null) return;

        Location eye = c.getEyeLocation();
        Vector look = eye.getDirection().normalize();
        Vector back = look.clone().multiply(-1);
        World w = eye.getWorld();
        Location gut = me.getLocation().add(0, me.getHeight() * 0.55, 0);

        if (selfDamage > 0 && me.getHealth() > 1.0) {
            me.setHealth(Math.max(1.0, me.getHealth() - selfDamage));
            RedpoolVfx.notifyHealthChanged(me);
        }
        me.playHurtAnimation(0);
        me.swingMainHand();
        stabSound.play(gut, c);
        w.spawnParticle(Particle.DUST, gut.clone().add(look.clone().multiply(0.3)),
                12, 0.15, 0.2, 0.15, 0, RedpoolVfx.BLOOD);

        Location tip = gut.clone().add(back.clone().multiply(1.1));
        w.spawnParticle(Particle.DUST, tip, 22, 0.2, 0.25, 0.2, 0, RedpoolVfx.BLOOD_DARK);
        RedpoolPrimary.of(hero).ifPresent(primary -> ItemDisplayBuilder.create(gut.clone().add(back.clone().multiply(0.4)))
                .item(primary.katanaItem(hero))
                .scale(1.1f)
                .oriented(back, 0)
                .lifetime(10)
                .spawn());

        Set<LivingEntity> victims = new HashSet<>();
        double effectiveRange = PracticeManager.clampPracticeRange(hero, gut, back, range);
        if (effectiveRange > 0) {
            double effectiveWidth = (effectiveRange / range) * width;
            victims.addAll(Hitbox.cone(gut, back, effectiveWidth, effectiveRange)
                    .exclude(me)
                    .excludeTeammates(me)
                    .filter(v -> PracticeManager.isWithinPracticeBounds(hero, v.getLocation()))
                    .checkWalls(true)
                    .get());
        }

        Vector flatBack = back.clone().setY(0);
        for (LivingEntity v : Hitbox.sphere(gut, closeRadius)
                .exclude(me)
                .excludeTeammates(me)
                .filter(victim -> PracticeManager.isWithinPracticeBounds(hero, victim.getLocation()))
                .checkWalls(true)
                .get()) {
            Vector to = v.getLocation().toVector().subtract(me.getLocation().toVector()).setY(0);
            if (to.lengthSquared() > 1.0E-6 && flatBack.lengthSquared() > 1.0E-6
                    && to.normalize().dot(flatBack.clone().normalize()) > 0.2) {
                victims.add(v);
            }
        }

        boolean landed = false;
        for (LivingEntity v : List.copyOf(victims)) {
            if (!v.isValid() || v.isDead()) continue;
            if (!hit(hero, v)
                    .damage(damage)
                    .knockback(knockback)
                    .verticalKnockback(verticalKnockback)
                    .direction(back)
                    .execute()) {
                continue;
            }
            Location chest = v.getLocation().add(0, v.getHeight() * 0.6, 0);
            w.spawnParticle(Particle.DUST, chest, 24, 0.25, 0.35, 0.25, 0, RedpoolVfx.BLOOD_DARK);
            w.spawnParticle(Particle.CRIT, chest, 16, 0.3, 0.3, 0.3, 0.4);
            hitSound.play(chest, c);
            landed = true;
        }

        if (landed) {
            healLeft = heal;
            healPerTick = heal / healTicks;
            c.sendActionBar(Component.text("THROUGH ONESELF!", NamedTextColor.RED).decorate(TextDecoration.BOLD));
        } else {
            missSound.play(gut, c);
            c.sendActionBar(Component.text("...that was just stabbing myself.", NamedTextColor.GRAY));
        }
    }

    @Override
    protected void onTick(Hero hero) {
        if (healLeft <= 0) return;
        Controller c = hero.getController();
        LivingEntity me = c != null ? c.getEntity() : null;
        if (me == null || me.isDead() || hero.isRespawning()) {
            healLeft = 0;
            return;
        }
        double step = Math.min(healLeft, healPerTick);
        healLeft -= step;
        var max = me.getAttribute(Attribute.MAX_HEALTH);
        double cap = max != null ? max.getValue() : 20.0;
        me.setHealth(Math.min(cap, me.getHealth() + step));
        RedpoolVfx.notifyHealthChanged(me);
        if (Math.round(healLeft / healPerTick) % 5 == 0) {
            me.getWorld().spawnParticle(Particle.HEART, me.getLocation().add(0, me.getHeight() + 0.2, 0),
                    1, 0.2, 0.1, 0.2, 0);
        }
    }

    @Override
    public void onDeath(Hero hero) {
        super.onDeath(hero);
        healLeft = 0;
    }

    @Override
    public void onOwnerLost(Hero hero) {
        super.onOwnerLost(hero);
        healLeft = 0;
    }
}
