package me.stolyy.heroes.ability.kit.mrmonster;

import me.stolyy.heroes.ability.template.LeapSlam;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.physics.Interactions;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.Vector;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Mr. Monster's primary ({@code type: monsterleap}, Rampage): one {@link LeapSlam} cycle. While he
 * rises, a sphere of {@code rise_hit.radius} travels with him and carries each enemy it touches
 * along his launch velocity, so the slam has someone to land on. The carry is static and ignores
 * his knockback-dealt multiplier, so Monster Within rage never throws a victim past him. Sneaking
 * at the press leaps without the descent or the landing hit.
 */
public class MonsterLeap extends LeapSlam {
    private final double riseRadius;
    private final double riseDamage;

    private final Map<UUID, Long> riseHitHistory = new HashMap<>();
    private Vector carryVelocity = new Vector();
    private boolean launchOnly = false;

    public MonsterLeap(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.riseRadius = Configs.requireDouble(this.config, "rise_hit.radius");
        this.riseDamage = Configs.requireDouble(this.config, "rise_hit.damage");
    }

    @Override
    protected boolean canUse(Hero hero) {
        return !isActive() && super.canUse(hero);
    }

    @Override
    protected void onLeapStart(Hero hero) {
        launchOnly = hero.getController().isSneaking();
        riseHitHistory.clear();
    }

    @Override
    protected void onLaunch(Hero hero, Vector launchVelocity) {
        carryVelocity = launchVelocity;
    }

    @Override
    protected void onRiseTick(Hero hero) {
        LivingEntity self = hero.getController().getEntity();
        Hitbox.sphere(hero.getController().getCenter(), riseRadius)
                .exclude(self)
                .excludeTeammates(self)
                .filter(victim -> PracticeManager.isWithinPracticeBounds(hero, victim.getLocation()))
                .shareHitHistory(riseHitHistory)
                .onHit((victim, loc) -> onRiseHit(hero, victim))
                .check();
    }

    private void onRiseHit(Hero hero, LivingEntity victim) {
        playHitFeedback(hero, victim);
        // Magnitude KB_DIVISOR along the raw launch velocity comes out as exactly that velocity.
        hit(hero, victim)
                .damage(riseDamage)
                .knockback(Interactions.KB_DIVISOR)
                .direction(carryVelocity.clone())
                .processDirection(false)
                .staticKnockback()
                .useDealtMultiplier(false)
                .execute();
    }

    @Override
    protected boolean skipsDescent(Hero hero) {
        return launchOnly;
    }

    @Override
    protected void onLeapEnd(Hero hero) {
        riseHitHistory.clear();
        launchOnly = false;
    }
}
