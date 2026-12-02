package me.stolyy.heroes.ability.kit.mrmonster;

import me.stolyy.heroes.ability.template.Dash;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.mechanics.StatusEffects;
import me.stolyy.heroes.physics.Interactions;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;

/**
 * Mr. Monster's primary ({@code type: monsterdash}): a fluid two-part pitch-following dash.
 * Always performs both lunges (even if Dash 1 whiffs), separated by a short coast gap during
 * which Dash 2 re-aims along the current crosshair. Dash 1 uses static knockback exempt from
 * attacker knockback-dealt multipliers so Monster Within never breaks the combo into Dash 2.
 */
public class MonsterDash extends Dash {

    private record DashParams(
            double speed,
            int duration,
            double radius,
            double damage,
            double knockback,
            double exitVelocityFactor,
            int hitboxGraceTicks,
            boolean staticKnockback,
            boolean useDealtMultiplier,
            double verticalKnockback,
            @Nullable Double kbPitchDeg
    ) {
        static DashParams of(ConfigurationSection section) {
            return new DashParams(
                    Configs.requireDouble(section, "speed"),
                    Configs.requireInt(section, "duration"),
                    Configs.requireDouble(section, "radius"),
                    Configs.requireDouble(section, "damage"),
                    Configs.requireDouble(section, "knockback"),
                    Configs.requireDouble(section, "exit_velocity_factor"),
                    Configs.requireInt(section, "hitbox_grace_ticks"),
                    Configs.requireBoolean(section, "static_knockback"),
                    Configs.requireBoolean(section, "use_dealt_multiplier"),
                    Configs.requireDouble(section, "vertical_knockback"),
                    section.contains("kb_pitch_deg") ? Configs.requireDouble(section, "kb_pitch_deg") : null
            );
        }
    }

    private final DashParams firstDash;
    private final DashParams secondDash;
    private final int delayTicks;

    private DashParams activeParams;
    private boolean sequenceActive;
    private boolean secondQueued;
    private int delayLeft = -1;
    private boolean delayArmedThisTick;

    public MonsterDash(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.firstDash = DashParams.of(Configs.requireSection(this.config, "dash1"));
        this.secondDash = DashParams.of(Configs.requireSection(this.config, "dash2"));
        this.delayTicks = Configs.requireInt(this.config, "delay_ticks");
        this.activeParams = this.firstDash;
    }

    @Override
    protected boolean canUse(Hero hero) {
        return !sequenceActive && super.canUse(hero);
    }

    @Override
    public void perform(Hero hero) {
        sequenceActive = true;
        secondQueued = true;
        delayLeft = -1;
        delayArmedThisTick = false;
        applyParams(firstDash);
        super.perform(hero);
    }

    @Override
    protected void onDashEnd(Hero hero) {
        if (secondQueued) {
            delayLeft = delayTicks;
            delayArmedThisTick = true;
        } else {
            sequenceActive = false;
        }
    }

    @Override
    protected void onDashTick(Hero hero) {
        if (currentDash != null) return;
        if (!sequenceActive) return;

        // Claude #6: if a status blocking abilities lands during the gap, cancel Dash 2.
        if (hero.isRespawning() || hero.isEliminated()
                || hero.status().blocks(StatusEffects.Restriction.ABILITIES)) {
            cancelSequence();
            return;
        }

        if (delayArmedThisTick) {
            delayArmedThisTick = false;
            return;
        }
        if (delayLeft > 0) {
            delayLeft--;
            return;
        }
        if (delayLeft == 0) {
            delayLeft = -1;
            secondQueued = false;
            applyParams(secondDash);
            super.perform(hero);
        }
    }

    @Override
    protected void applyInteraction(Hero hero, LivingEntity victim, Vector dashDir) {
        Interactions.InteractionBuilder interaction = hit(hero, victim)
                .damage(calcDamage(hero, victim))
                .knockback(calcKnockback(hero, victim))
                .verticalKnockback(activeParams.verticalKnockback())
                .direction(dashDir);
        if (activeParams.staticKnockback()) {
            interaction.staticKnockback();
        }
        interaction.useDealtMultiplier(activeParams.useDealtMultiplier());
        if (activeParams.kbPitchDeg() != null) {
            interaction.pitch(activeParams.kbPitchDeg());
        }
        if (interaction.execute()) {
            applyHitStatus(hero, victim);
        }
    }

    private void applyParams(DashParams params) {
        this.activeParams = params;
        setBaseSpeed(params.speed());
        this.ticks = params.duration();
        setBaseRadius(params.radius());
        setBaseDamage(params.damage());
        setBaseKnockback(params.knockback());
        this.exitVelocityFactor = params.exitVelocityFactor();
        this.hitboxGraceTicks = params.hitboxGraceTicks();
        this.verticalKnockback = params.verticalKnockback();
        this.kbPitchDeg = params.kbPitchDeg();
    }

    private void cancelSequence() {
        sequenceActive = false;
        secondQueued = false;
        delayLeft = -1;
        delayArmedThisTick = false;
    }

    @Override
    public void onDeath(Hero hero) {
        super.onDeath(hero);
        cancelSequence();
    }

    @Override
    public void onOwnerLost(Hero hero) {
        super.onOwnerLost(hero);
        cancelSequence();
    }
}
