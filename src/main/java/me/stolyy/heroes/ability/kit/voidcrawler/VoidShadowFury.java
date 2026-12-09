package me.stolyy.heroes.ability.kit.voidcrawler;

import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.ability.template.ActiveAbility;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.game.GameManager;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.physics.Hitbox;
import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/**
 * Void Crawler's ultimate ({@code type: voidshadowfury}): fills Void Energy, gives the caster
 * night vision for the duration, and keeps enemies in range under a blinking darkness effect.
 */
public class VoidShadowFury extends ActiveAbility {
    private static final int DARKNESS_DURATION_TICKS = 60;

    private final int blinkPeriodTicks;
    private final int blinkOffTicks;
    private int blinkTick = 0;

    private final Set<UUID> darkened = new HashSet<>();

    public VoidShadowFury(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        rejectLegacyKey("speed_buff", "'modifiers:' (SPEED add)");
        this.blinkPeriodTicks = Configs.requireInt(this.config, "blink_period_ticks");
        this.blinkOffTicks = Configs.requireInt(this.config, "blink_off_ticks");
    }

    @Override
    protected void onActivate(Hero hero) {
        hero.getEnergy().blockRegen(this);
        hero.getEnergy().setEnergy(hero.getEnergy().getMaxEnergy());
        blinkTick = 0;
        // Infinite and removed by hand: a timed night vision flickers through its last ten seconds.
        hero.getController().addPotionEffect(new PotionEffect(
                PotionEffectType.NIGHT_VISION, PotionEffect.INFINITE_DURATION, 0, false, false, false));
    }

    @Override
    protected void onActiveTick(Hero hero) {
        boolean blinkOff = (blinkTick % blinkPeriodTicks) >= blinkPeriodTicks - blinkOffTicks;
        blinkTick++;
        if (blinkOff) {
            clearDarkness();
        } else {
            Hitbox.sphere(hero.getController().getLocation(), radius)
                    .exclude(hero.getController().getEntity())
                    .excludeTeammates(hero.getController().getEntity())
                    .filter(victim -> PracticeManager.isWithinPracticeBounds(hero, victim.getLocation()))
                    .onHit(victim -> applyDarkness(hero, victim))
                    .check();
        }
    }

    private void applyDarkness(Hero hero, LivingEntity victim) {
        if (GameManager.canTarget(hero.getController().getEntity(), victim)) {
            victim.addPotionEffect(new PotionEffect(
                    PotionEffectType.DARKNESS, DARKNESS_DURATION_TICKS, 1, false, false, false));
            darkened.add(victim.getUniqueId());
        }
    }

    @Override
    protected void onDeactivate(Hero hero) {
        hero.getController().removePotionEffect(PotionEffectType.NIGHT_VISION);
        clearDarkness();
        hero.getEnergy().unblockRegen(this);
    }

    private void clearDarkness() {
        for (UUID id : darkened) {
            if (Bukkit.getEntity(id) instanceof LivingEntity living) {
                living.removePotionEffect(PotionEffectType.DARKNESS);
            }
        }
        darkened.clear();
    }
}