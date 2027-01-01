package me.stolyy.heroes.ability.kit.tinmanator;

import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.ability.template.Projectile;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.mechanics.StatusEffects;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.physics.Interactions;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;

/**
 * Tinmanator's secondary ({@code type: chainreel}): a hook on a chain that drags the enemy it hits to him at
 * {@code pull_speed} until they are {@code stop_distance} blocks away, then keeps them there for {@code hold_time}. His {@code status:} is what holds them on the
 * hook, so whatever ends it (its duration, or knockback with {@code break_on_knockback}) lets go of them.
 */
public class ChainReel extends Projectile {
    private static final double HAND_HEIGHT = 1.1;

    private final double pullSpeed;
    private final double stopDistance;
    private final int holdTicks;
    private final int reelSoundInterval;
    private final SoundEffect reelSound;
    private final ChainLine chain;

    private @Nullable LivingEntity hooked;
    private int reelTicks;
    private int heldTicks;

    public ChainReel(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        if (hitStatus == null) throw new IllegalStateException("ChainReel needs a status: section, it is what holds the victim on the hook");
        this.pullSpeed = Configs.requireDouble(this.config, "pull_speed");
        this.stopDistance = Configs.requireDouble(this.config, "stop_distance");
        this.holdTicks = (int) Math.round(Configs.requireDouble(this.config, "hold_time") * Heroes.TICKS_PER_SECOND);
        this.reelSound = SoundEffect.optional(this.config, "visuals.reel_sound");
        this.reelSoundInterval = Configs.requireInt(this.config, "visuals.reel_sound_interval");
        Material link = Material.matchMaterial(Configs.requireString(this.config, "visuals.chain_block"));
        if (link == null || !link.isBlock()) throw new IllegalStateException("ChainReel visuals.chain_block is not a block");
        this.chain = new ChainLine(link, Configs.requireDouble(this.config, "visuals.chain_thickness"));
    }

    @Override
    protected boolean canUse(Hero hero) {
        return !Kebabercycle.isBusy(hero) && activeProjectiles.isEmpty() && hooked == null;
    }

    @Override
    protected void onImpact(Hero hero, Location location, @Nullable LivingEntity victim, ImpactCause cause) {
        // Not on the hook when the hit was refused, or when they can't be held at all.
        if (victim == null || !StatusEffects.hasFrom(victim, this)) return;
        hooked = victim;
        reelTicks = 0;
        heldTicks = 0;
    }

    @Override
    protected void onProjectileTick(Hero hero) {
        if (hooked != null) reel(hero);
        Location hand = hero.getController().getLocation().add(0, HAND_HEIGHT, 0);
        if (hooked != null) {
            chain.stretch(hand, hooked.getLocation().add(0, hooked.getHeight() * 0.6, 0));
        } else if (!activeProjectiles.isEmpty()) {
            chain.stretch(hand, activeProjectiles.getFirst().getLocation());
        } else {
            chain.remove();
        }
    }

    private void reel(Hero hero) {
        Location self = hero.getController().getLocation();
        if (!hooked.isValid() || !Hitbox.isAlive(hooked) || !hooked.getWorld().equals(self.getWorld())
                || !PracticeManager.isWithinPracticeBounds(hero, hooked.getLocation())
                || !StatusEffects.hasFrom(hooked, this)) {
            letGo();
            return;
        }
        Vector way = self.toVector().subtract(hooked.getLocation().toVector());
        double distance = way.length();
        // Once they have arrived they stay put, also when he steps back from them.
        if (heldTicks > 0 || distance <= stopDistance) {
            Interactions.applyVelocity(hooked, new Vector()); // so they don't fly on past him
            if (heldTicks++ >= holdTicks) letGo();
            return;
        }
        Interactions.applyVelocity(hooked, way.multiply(Math.min(pullSpeed, distance - stopDistance / 2) / distance));
        hooked.setFallDistance(0);
        if (reelTicks++ % reelSoundInterval == 0) reelSound.play(hooked.getLocation());
    }

    private void letGo() {
        if (hooked == null) return;
        StatusEffects.removeFrom(hooked, this);
        hooked = null;
    }

    private void stop() {
        letGo();
        for (ProjectileInstance hook : new ArrayList<>(activeProjectiles)) hook.cleanup();
        activeProjectiles.clear();
        chain.remove();
    }

    @Override
    public void onDeath(Hero hero) {
        super.onDeath(hero);
        stop();
    }

    @Override
    public void onOwnerLost(Hero hero) {
        stop();
        super.onOwnerLost(hero);
    }
}
