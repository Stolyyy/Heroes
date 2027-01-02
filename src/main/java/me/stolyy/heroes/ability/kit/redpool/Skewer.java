package me.stolyy.heroes.ability.kit.redpool;

import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.mechanics.StatusEffects;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.util.GameConfigManager;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.AbstractDisplayBuilder;
import me.stolyy.heroes.vfx.effect.ItemDisplayBuilder;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import me.stolyy.heroes.vfx.effect.VisualEffect;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.Vector;

/**
 * Skewer ({@code type: skewer}): a long katana thrust along his aim. Sneaking, he stabs through himself
 * instead ({@code behind:}), which only reaches what is behind him, hits much harder and costs him
 * {@code self_damage}. That one ignores how far up or down he looks.
 * With {@code sneak_stabs_behind: false} it only ever goes forward, and {@link Backstab} has the other one.
 */
public class Skewer extends BaseAbility {
    private static final int DISPLAY_TICKS = 8;
    private static final int THRUST_TICKS = 2;
    private static final float BLADE_SCALE = 2.6f;
    /** Where the blade starts and ends, as shares of the range. */
    private static final double THRUST_FROM = 0.1;
    private static final double THRUST_TO = 0.6;
    private static final double SPRAY_LENGTH = 3.0;
    private static final int LUNGE_TICKS = 3;
    /** Share of the lunge's speed he keeps when it is over. */
    private static final double LUNGE_EXIT = 0.25;

    private final Stab front;
    private final Stab behind;
    private final double selfDamage;
    private final boolean sneakStabsBehind;

    private Vector lungeStep = new Vector();
    private int lungeTicksLeft;

    /** One of the two thrusts: {@code radius} is how far off its line it reaches. */
    private record Stab(double range, double radius, double damage, double knockback, double verticalKnockback, double lunge,
                        SoundEffect stabSound, SoundEffect hitSound, VisualEffect hitVisual) {
        static Stab parse(ConfigurationSection config) {
            return new Stab(
                    Configs.requireDouble(config, "range"),
                    Configs.requireDouble(config, "radius"),
                    Configs.requireDouble(config, "damage"),
                    Configs.requireDouble(config, "knockback"),
                    Configs.requireDouble(config, "vertical_knockback"),
                    Configs.requireDouble(config, "lunge"),
                    SoundEffect.optional(config, "stab_sound"),
                    SoundEffect.optional(config, "hit_sound"),
                    VisualEffect.optional(config, "hit_visual"));
        }
    }

    public Skewer(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.front = Stab.parse(Configs.requireSection(this.config, "front"));
        ConfigurationSection behindConfig = Configs.requireSection(this.config, "behind");
        this.behind = Stab.parse(behindConfig);
        this.selfDamage = Configs.requireDouble(behindConfig, "self_damage");
        this.sneakStabsBehind = Configs.requireBoolean(this.config, "sneak_stabs_behind");
    }

    @Override
    protected boolean canUse(Hero hero) {
        return !NotDeadYet.isHeadless(hero);
    }

    @Override
    public void perform(Hero hero) {
        stab(hero, sneakStabsBehind && hero.getController().isSneaking());
    }

    void stab(Hero hero, boolean backwards) {
        Controller controller = hero.getController();
        Stab stab = backwards ? behind : front;
        Location from = backwards ? controller.getCenter() : controller.getEyeLocation().subtract(0, 0.3, 0);
        Vector direction = backwards ? backOf(controller) : controller.getLocation().getDirection().normalize();
        controller.getEntity().swingMainHand();
        stab.stabSound().play(from, controller);
        if (backwards) woundSelf(controller, from);
        thrust(hero, stab, from, direction);
        startLunge(hero, direction, stab.lunge());

        boolean landed = false;
        LivingEntity self = controller.getEntity();
        double reach = PracticeManager.clampPracticeRange(hero, from, direction, stab.range());
        if (reach > 0) {
            for (LivingEntity victim : Hitbox.box(from, direction, stab.radius() * 2, stab.radius() * 2, reach)
                    .exclude(self)
                    .excludeTeammates(self)
                    .filter(v -> PracticeManager.isWithinPracticeBounds(hero, v.getLocation()))
                    .filter(v -> isOnSide(self, v, direction))
                    .checkWalls(true)
                    .get()) {
                landed |= hit(hero, victim)
                        .damage(stab.damage())
                        .knockback(stab.knockback())
                        .verticalKnockback(stab.verticalKnockback())
                        .direction(direction)
                        .execute();
                Location chest = victim.getLocation().add(0, victim.getHeight() * 0.6, 0);
                stab.hitSound().play(chest, controller);
                stab.hitVisual().play(chest, direction);
                if (backwards) spray(chest, direction);
            }
        }
        if (landed && backwards) controller.sendActionBar(GameConfigManager.getMessage("ability.redpool.through-oneself-hit"));
    }

    /** He goes with the blade: {@code distance} blocks over the ground or through the air, along the stab but level. */
    private void startLunge(Hero hero, Vector direction, double distance) {
        Vector level = direction.clone().setY(0);
        if (distance <= 0 || level.lengthSquared() < 1.0E-4 || hero.status().blocks(StatusEffects.Restriction.MOVE)) return;
        lungeStep = level.normalize().multiply(distance / LUNGE_TICKS);
        lungeTicksLeft = LUNGE_TICKS;
        hero.getController().setVelocity(lungeStep);
    }

    @Override
    protected void onTick(Hero hero) {
        if (lungeTicksLeft == 0) return;
        if (KatanaDash.isBusy(hero) || SwordThrow.isFlying(hero) || hero.status().blocks(StatusEffects.Restriction.MOVE)) {
            lungeTicksLeft = 0;
            return;
        }
        lungeTicksLeft--;
        hero.getController().setVelocity(lungeTicksLeft > 0 ? lungeStep : lungeStep.clone().multiply(LUNGE_EXIT));
    }

    @Override
    public void onKnockbackTaken(Hero hero, Entity source, Vector knockback) {
        super.onKnockbackTaken(hero, source, knockback);
        lungeTicksLeft = 0;
    }

    @Override
    public void onDeath(Hero hero) {
        super.onDeath(hero);
        lungeTicksLeft = 0;
    }

    /** The box reaches a little past its start, so someone touching him from the other side would be hit too. */
    private static boolean isOnSide(LivingEntity self, LivingEntity victim, Vector direction) {
        return victim.getBoundingBox().getCenter().subtract(self.getBoundingBox().getCenter()).dot(direction) > 0;
    }

    private static Vector backOf(Controller controller) {
        double yaw = Math.toRadians(controller.getLocation().getYaw());
        return new Vector(Math.sin(yaw), 0, -Math.cos(yaw));
    }

    private void woundSelf(Controller controller, Location gut) {
        LivingEntity self = controller.getEntity();
        if (selfDamage > 0 && self.getHealth() > 1.0) {
            self.setHealth(Math.max(1.0, self.getHealth() - selfDamage)); // never kills him
            RedpoolVfx.notifyHealthChanged(self);
        }
        self.playHurtAnimation(0);
        gut.getWorld().spawnParticle(Particle.DUST, gut, 24, 0.2, 0.25, 0.2, 0, RedpoolVfx.BLOOD);
    }

    /** Blood thrown out of the far side of whoever he ran through. */
    private static void spray(Location chest, Vector direction) {
        for (double out = 0.3; out <= SPRAY_LENGTH; out += 0.3) {
            double spread = 0.08 + out * 0.16;
            chest.getWorld().spawnParticle(Particle.DUST, chest.clone().add(direction.clone().multiply(out)),
                    5, spread, spread, spread, 0, RedpoolVfx.BLOOD);
        }
    }

    private void thrust(Hero hero, Stab stab, Location from, Vector direction) {
        ItemDisplay blade = ItemDisplayBuilder.create(from.clone().add(direction.clone().multiply(stab.range() * THRUST_FROM)))
                .item(RedpoolVfx.katanaItem(hero))
                .transformType(ItemDisplay.ItemDisplayTransform.NONE)
                .uprightModel()
                .scale(BLADE_SCALE)
                .oriented(direction, 0)
                .smooth(THRUST_TICKS, 0)
                .lifetime(DISPLAY_TICKS)
                .spawn();
        Location out = AbstractDisplayBuilder.canonical(from.clone().add(direction.clone().multiply(stab.range() * THRUST_TO)));
        // A tick after it appears, or the client would draw it already thrust out.
        Bukkit.getScheduler().runTaskLater(Heroes.getInstance(), () -> {
            if (blade.isValid()) blade.teleport(out);
        }, 1L);
        for (double at = 1.0; at <= stab.range(); at += 0.5) {
            from.getWorld().spawnParticle(Particle.CRIT, from.clone().add(direction.clone().multiply(at)), 1, 0.02, 0.02, 0.02, 0);
        }
    }
}
