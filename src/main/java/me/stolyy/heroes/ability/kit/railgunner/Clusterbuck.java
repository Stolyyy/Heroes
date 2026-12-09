package me.stolyy.heroes.ability.kit.railgunner;

import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.ability.template.Projectile;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.CosmeticManager;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.util.Vector;

/**
 * Railgunner's ultimate ({@code type: clusterbuck}): the press announces the ult and starts the
 * arming period ({@code windup}), during which the railgun cannot fire. When it ends the launcher
 * is in hand and the next right-click fires the rocket; an unfired rocket lapses with the arm
 * window ({@code active_duration}).
 */
public class Clusterbuck extends Projectile {
    private final SoundEffect activationSound;

    private final String armedItemTexture;
    private final String armedItemSkin;

    private final double kick;
    private final double kickY;

    private boolean armed = false;

    public Clusterbuck(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.activationSound = new SoundEffect(Configs.requireSection(this.config, "visuals.activation_sound"));
        this.armedItemTexture = Configs.requireString(this.config, "armed_item_texture");
        this.armedItemSkin = Configs.requireString(this.config, "armed_item_skin");
        this.kick = Configs.requireDouble(this.config, "kick");
        this.kickY = Configs.requireDouble(this.config, "kick_y");
    }

    public boolean isArmed() {
        return armed;
    }

    @Override
    protected void playActivationSound(Hero hero) {
        // The activation sound plays at the press in onCast(); suppress a replay when fire() calls super.perform().
    }

    @Override
    protected void onCast(Hero hero) {
        hero.findAbility(Deadeye.class).ifPresent(deadeye -> deadeye.cancel(hero));
        activationSound.play(hero.getController().getLocation(), hero.getController());
        long armingMs = windupMs(hero);
        if (armingMs > 0) {
            hero.suppressPrimary((int) Math.ceil(armingMs / (double) Heroes.MS_PER_TICK));
        }
    }

    @Override
    public void perform(Hero hero) {
        hero.findAbility(Deadeye.class).ifPresent(deadeye -> deadeye.cancel(hero));
        armed = true;
        CosmeticManager.setHeldModel(hero, armedItemTexture, armedItemSkin);
        hero.setPrimaryOverride(() -> fire(hero));
        hero.getController().sendActionBar(
                Component.text("Rocket armed — right-click to fire", NamedTextColor.GOLD));
    }

    private void fire(Hero hero) {
        if (!armed) return;
        armed = false;
        cooldown.reset();
        restoreHeldModel(hero);
        super.perform(hero);
        applyKick(hero);
    }

    private void applyKick(Hero hero) {
        Vector back = hero.getController().getEyeLocation().getDirection().multiply(-kick);
        back.setY(back.getY() + kickY);
        hero.getController().setVelocity(hero.getController().getVelocity().add(back));
    }

    @Override
    protected void onProjectileTick(Hero hero) {
        if (armed && !getCooldownObject().isInUse()) {
            armed = false;
            restoreHeldModel(hero);
            hero.clearPrimaryOverride();
        }
    }

    @Override
    public void onDeath(Hero hero) {
        super.onDeath(hero);
        if (armed) {
            armed = false;
            restoreHeldModel(hero);
            hero.clearPrimaryOverride();
        }
    }

    private void restoreHeldModel(Hero hero) {
        CosmeticManager.setHeldModel(hero, CosmeticManager.defaultHeldTexture(hero));
    }
}
