package me.stolyy.heroes.ability.kit.sgt;

import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.ability.template.Dash;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.util.Vector;

public class ShieldBash extends Dash {
    private final SoundEffect windupSound;

    private Vector pendingDirection;

    public ShieldBash(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.windupSound = new SoundEffect(Configs.requireSection(this.config, "visuals.windup_sound"));
    }

    @Override
    protected void onCast(Hero hero) {
        pendingDirection = hero.getController().getLocation().getDirection().normalize();
    }

    @Override
    protected void onWindupStart(Hero hero) {
        windupSound.play(hero.getController().getLocation(), hero.getController());
    }

    @Override
    protected Vector dashDirection(Hero hero) {
        return pendingDirection != null ? pendingDirection : super.dashDirection(hero);
    }

    @Override
    public void onDeath(Hero hero) {
        super.onDeath(hero);
        pendingDirection = null;
    }
}
