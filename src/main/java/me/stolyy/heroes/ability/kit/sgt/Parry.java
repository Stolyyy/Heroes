package me.stolyy.heroes.ability.kit.sgt;

import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import me.stolyy.heroes.vfx.effect.VisualEffect;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Entity;
import org.bukkit.util.Vector;

public class Parry extends BaseAbility {
    private final long parryWindowMs;
    private final long successInvulnMs;
    private final long buffDurationMs;

    private final double parryDamageTakenMultiplier;
    private final double parryKnockbackTakenMultiplier;
    private final double buffSpeedMultiplier;
    private final float energyRefund;
    private final Component chargedMessage;
    private final Component successTitle;
    private final Component successSubtitle;
    private final int titleFadeInTicks;
    private final int titleStayTicks;
    private final int titleFadeOutTicks;
    private final SoundEffect activationSound;
    private final SoundEffect successSound;
    private final SoundEffect missSound;
    private final VisualEffect successVisual;

    private final Object defenseKey = new Object();
    private final Object buffKey = new Object();

    private boolean windowActive;
    private long windowEndMs;

    private boolean invulnActive;
    private long invulnEndMs;

    private boolean buffApplied;
    private long buffEndMs;

    public Parry(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.parryWindowMs = Configs.requireLong(this.config, "parry_window_ms");
        this.successInvulnMs = Configs.requireLong(this.config, "success_invuln_ms");
        this.buffDurationMs = (long) (Configs.requireDouble(this.config, "buff_duration") * 1000);
        this.parryDamageTakenMultiplier = Configs.requireDouble(this.config, "parry_damage_taken_multiplier");
        this.parryKnockbackTakenMultiplier = Configs.requireDouble(this.config, "parry_knockback_taken_multiplier");
        this.buffSpeedMultiplier = Configs.requireDouble(this.config, "buff_speed_multiplier");
        this.energyRefund = (float) Configs.requireDouble(this.config, "energy_refund");
        this.chargedMessage = MiniMessage.miniMessage()
                .deserialize(Configs.requireString(this.config, "charged_message"));

        ConfigurationSection titleSection = Configs.requireSection(this.config, "visuals.success_title");
        this.successTitle = MiniMessage.miniMessage().deserialize(Configs.requireString(titleSection, "title"));
        this.successSubtitle = MiniMessage.miniMessage().deserialize(Configs.requireString(titleSection, "subtitle"));
        this.titleFadeInTicks = Configs.requireInt(titleSection, "fade_in_ticks");
        this.titleStayTicks = Configs.requireInt(titleSection, "stay_ticks");
        this.titleFadeOutTicks = Configs.requireInt(titleSection, "fade_out_ticks");

        this.activationSound = new SoundEffect(Configs.requireSection(this.config, "visuals.activation_sound"));
        this.successSound = new SoundEffect(Configs.requireSection(this.config, "visuals.success_sound"));
        this.missSound = new SoundEffect(Configs.requireSection(this.config, "visuals.miss_sound"));
        this.successVisual = VisualEffect.optional(this.config, "visuals.success_visual");
    }

    @Override
    protected boolean canUse(Hero hero) {
        return !cooldown.isInUse();
    }

    @Override
    public void perform(Hero hero) {
        if (!windowActive && !invulnActive) {
            hero.getAttributes().addDamageTakenMultiplier(defenseKey, parryDamageTakenMultiplier);
            hero.getAttributes().addKnockbackTakenMultiplier(defenseKey, parryKnockbackTakenMultiplier);
        }
        windowActive = true;
        invulnActive = false;
        windowEndMs = System.currentTimeMillis() + parryWindowMs;
        activationSound.play(hero.getController().getLocation(), hero.getController());
    }

    @Override
    protected void onTick(Hero hero) {
        if (windowActive && System.currentTimeMillis() >= windowEndMs) {
            closeWindow(hero);
            missSound.play(hero.getController().getLocation(), hero.getController());
        }
        if (invulnActive && System.currentTimeMillis() >= invulnEndMs) {
            endInvuln(hero);
        }
        if (buffApplied && System.currentTimeMillis() >= buffEndMs) {
            clearBuff(hero);
        }
        if (buffApplied) {
            hero.getController().sendActionBar(chargedMessage);
        }
    }

    @Override
    public void onDamageTaken(Hero hero, Entity source, double amount) {
        if (windowActive) blockSuccess(hero);
    }

    @Override
    public void onKnockbackTaken(Hero hero, Entity source, Vector knockback) {
        if (windowActive) blockSuccess(hero);
    }

    private void blockSuccess(Hero hero) {
        hero.getEnergy().changeEnergy(energyRefund);
        successSound.play(hero.getController().getLocation(), hero.getController());
        successVisual.play(hero.getController().getCenter());
        hero.getController().sendTitle(successTitle, successSubtitle,
                titleFadeInTicks, titleStayTicks, titleFadeOutTicks);
        applyBuff(hero);

        windowActive = false;
        invulnActive = true;
        invulnEndMs = System.currentTimeMillis() + successInvulnMs;
    }

    private void applyBuff(Hero hero) {
        buffEndMs = System.currentTimeMillis() + buffDurationMs;
        if (buffApplied) return;
        buffApplied = true;
        hero.getAttributes().addSpeedMultiplier(hero.getController(), buffKey, buffSpeedMultiplier);
    }

    private void clearBuff(Hero hero) {
        if (!buffApplied) return;
        buffApplied = false;
        hero.getAttributes().removeSpeedModifier(hero.getController(), buffKey);
    }

    private void closeWindow(Hero hero) {
        if (!windowActive) return;
        windowActive = false;
        removeDefenseModifiers(hero);
    }

    private void endInvuln(Hero hero) {
        if (!invulnActive) return;
        invulnActive = false;
        removeDefenseModifiers(hero);
    }

    private void removeDefenseModifiers(Hero hero) {
        hero.getAttributes().removeDamageTakenModifier(defenseKey);
        hero.getAttributes().removeKnockbackTakenModifier(defenseKey);
    }

    @Override
    public void onDeath(Hero hero) {
        super.onDeath(hero);
        closeWindow(hero);
        endInvuln(hero);
        clearBuff(hero);
    }

    @Override
    public void onOwnerLost(Hero hero) {
        super.onOwnerLost(hero);
        closeWindow(hero);
        endInvuln(hero);
        clearBuff(hero);
    }

    /** Fills toward the next parry; lit when it's ready. */
    @Override
    public me.stolyy.heroes.vfx.ui.PassiveHud passiveHud(Hero hero) {
        return me.stolyy.heroes.vfx.ui.PassiveHud.fromCooldown(me.stolyy.heroes.vfx.ui.PassiveHud.Icon.PARRY, cooldown,
                hero.getEnergy().getCurrentEnergy(), false);
    }
}
