package me.stolyy.heroes.ability.kit.deadpool;

import me.stolyy.heroes.ability.template.Dash;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.game.GameManager;
import me.stolyy.heroes.game.SpawnProtection;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.HeroManager;
import me.stolyy.heroes.hero.mechanics.StatusEffects;
import me.stolyy.heroes.physics.Interactions;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.AbstractDisplayBuilder;
import me.stolyy.heroes.vfx.effect.ItemDisplayBuilder;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;

/**
 * Katana Pop (SECONDARY). A short lunge with both katanas. Everyone it slices takes {@code damage} and is
 * popped straight up ({@code pop_velocity}); once they reach the top they hang there for {@code hang_time}
 * (their gravity x{@code hang_gravity}) - someone going straight up and down doesn't drift sideways, so it's
 * the easy setup for a Double Tap.
 */
public class KatanaPop extends Dash {
    private static final Object HANG_KEY = new Object();
    private static final double VANILLA_GRAVITY = 0.08;

    private final double popVelocity, hangGravity;
    private final int riseTicks, hangTicks;
    /** Popped victims: ticks until they start hanging (positive), then ticks of hanging left (negative). */
    private final Map<UUID, Integer> popped = new HashMap<>();

    public KatanaPop(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.popVelocity = Configs.requireDouble(this.config, "pop_velocity");
        this.hangGravity = Configs.requireDouble(this.config, "hang_gravity");
        this.hangTicks = Math.max(1, (int) Math.round(Configs.requireDouble(this.config, "hang_time") * 20));
        // About how long the pop takes to reach its top.
        this.riseTicks = Math.max(1, (int) Math.round(popVelocity / VANILLA_GRAVITY * 0.85));
    }

    @Override
    public void perform(Hero hero) {
        super.perform(hero);
        hero.getController().swingMainHand();
    }

    @Override
    protected void onHit(Hero hero, LivingEntity victim, Vector dashDir) {
        hitSound.play(victim.getEyeLocation(), hero.getController());
        hit(hero, victim).damage(calcDamage(hero, victim)).knockback(0).execute();
        slash(victim, dashDir);
        // The pop is a plain velocity, so it checks what a knockback would: allowed target, no spawn
        // protection, not pinned in place.
        LivingEntity self = hero.getController().getEntity();
        if (!GameManager.canTarget(self, victim) || SpawnProtection.isProtected(victim) || StatusEffects.isHeld(victim)) return;
        Interactions.applyVelocity(victim, new Vector(0, popVelocity, 0));
        popped.put(victim.getUniqueId(), riseTicks);
    }

    @Override
    protected void onDashTick(Hero hero) {
        if (popped.isEmpty()) return;
        Iterator<Map.Entry<UUID, Integer>> it = popped.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<UUID, Integer> e = it.next();
            Hero victim = HeroManager.getHero(e.getKey());
            Controller vc = victim != null ? victim.getController() : null;
            if (vc == null || victim.isRespawning()) {
                if (victim != null && vc != null) victim.getAttributes().removeGravityModifier(vc, HANG_KEY);
                it.remove();
                continue;
            }
            int t = e.getValue();
            if (t > 0) {
                if (t == 1) victim.getAttributes().addGravityMultiplier(vc, HANG_KEY, hangGravity); // reached the top
                e.setValue(t == 1 ? -hangTicks : t - 1);
            } else if (t < 0) {
                if (t == -1) {
                    victim.getAttributes().removeGravityModifier(vc, HANG_KEY);
                    it.remove();
                } else {
                    e.setValue(t + 1);
                    if (t % 3 == 0) vc.getLocation().getWorld().spawnParticle(Particle.CLOUD, vc.getLocation(), 1, 0.2, 0, 0.2, 0.01);
                }
            }
        }
    }

    /** Two katanas crossing in an X over whoever got sliced. */
    private void slash(LivingEntity victim, Vector dashDir) {
        Location c = victim.getLocation().add(0, victim.getHeight() * 0.6, 0);
        c.getWorld().spawnParticle(Particle.SWEEP_ATTACK, c, 2, 0.3, 0.3, 0.3, 0);
        c.getWorld().spawnParticle(Particle.CRIT, c, 12, 0.3, 0.4, 0.3, 0.3);
        float yaw = (float) Math.toDegrees(Math.atan2(-dashDir.getX(), dashDir.getZ()));
        for (int k = 0; k < 2; k++) {
            float roll = (float) Math.toRadians(k == 0 ? 45 : -45);
            ItemDisplay sword = ItemDisplayBuilder.create(AbstractDisplayBuilder.canonical(c))
                    .item(new ItemStack(Material.NETHERITE_SWORD))
                    .scale(1.1f)
                    .lifetime(7)
                    .spawn();
            Quaternionf rot = AbstractDisplayBuilder.yawRotation(yaw).rotateZ(roll);
            AbstractDisplayBuilder.edit(sword, t -> new Transformation(t.getTranslation(), rot, t.getScale(), t.getRightRotation()));
        }
    }

    private void releaseAll() {
        for (UUID id : popped.keySet()) {
            Hero victim = HeroManager.getHero(id);
            if (victim != null && victim.getController() != null) {
                victim.getAttributes().removeGravityModifier(victim.getController(), HANG_KEY);
            }
        }
        popped.clear();
    }

    @Override
    public boolean isIndependent() {
        return !popped.isEmpty(); // someone left hanging still comes down if Deadpool is knocked out
    }

    @Override
    public void onOwnerLost(Hero hero) {
        super.onOwnerLost(hero);
        releaseAll();
    }
}
