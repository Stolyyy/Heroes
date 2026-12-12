package me.stolyy.heroes.ability.kit.pochita;

import me.stolyy.heroes.game.GameManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.ability.template.ActiveAbility;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;

import java.util.ArrayList;
import java.util.List;

/**
 * Pochita's ultimate: declarative stat buffs and {@code active_skin} are handled by
 * {@link ActiveAbility}; while active, every jab that lands is followed by {@code chain_hits}
 * knockback-free hits on the same victim.
 */
public class HeroOfHell extends ActiveAbility {
    private final int chainHits;
    private final int chainHitIntervalTicks;
    private final double chainHitDamage;
    private final List<ChainHits> pending = new ArrayList<>();

    /** The chain hits still owed to one jabbed victim. */
    private static final class ChainHits {
        final LivingEntity victim;
        int hitsLeft;
        int ticksToNext;

        ChainHits(LivingEntity victim, int hitsLeft, int ticksToNext) {
            this.victim = victim;
            this.hitsLeft = hitsLeft;
            this.ticksToNext = ticksToNext;
        }
    }

    public HeroOfHell(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        rejectLegacyKey("hell_skin", "'active_skin'");
        rejectLegacyKey("damage_taken_multiplier", "'modifiers:' (DAMAGE_TAKEN mult)");
        rejectLegacyKey("damage_dealt_multiplier", "'modifiers:' (DAMAGE_DEALT mult)");
        rejectLegacyKey("energy_regen_multiplier", "'modifiers:' (ENERGY_REGEN_PER_SECOND mult)");
        this.chainHits = Configs.requireInt(this.config, "chain_hits");
        if (chainHits < 0) {
            throw new IllegalStateException("HeroOfHell chain_hits must be >= 0, got " + chainHits);
        }
        this.chainHitIntervalTicks = Configs.requireInt(this.config, "chain_hit_interval_ticks");
        if (chainHitIntervalTicks < 1) {
            throw new IllegalStateException("HeroOfHell chain_hit_interval_ticks must be >= 1, got "
                    + chainHitIntervalTicks);
        }
        this.chainHitDamage = Configs.requireDouble(this.config, "chain_hit_damage");
    }

    @Override
    public void onJabHit(Hero hero, LivingEntity victim) {
        if (isActive() && chainHits > 0) {
            pending.add(new ChainHits(victim, chainHits, chainHitIntervalTicks));
        }
    }

    // Runs past the ult's end too: hits owed to a jab that landed while active still land.
    @Override
    protected void onAlwaysTick(Hero hero) {
        if (pending.isEmpty()) return;
        LivingEntity self = hero.getController().getEntity();
        for (ChainHits chain : new ArrayList<>(pending)) {
            if (--chain.ticksToNext > 0) continue;
            if (chain.victim.isValid() && Hitbox.isAlive(chain.victim)
                    && GameManager.canTarget(self, chain.victim)) {
                hit(hero, chain.victim).damage(chainHitDamage).execute();
            }
            chain.ticksToNext = chainHitIntervalTicks;
            if (--chain.hitsLeft <= 0) pending.remove(chain);
        }
    }

    @Override
    protected void onActiveDeath(Hero hero) {
        pending.clear();
    }

    @Override
    protected void onActiveOwnerLost(Hero hero) {
        pending.clear();
    }
}
