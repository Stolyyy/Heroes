package me.stolyy.heroes.ability.kit.pochita;

import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import me.stolyy.heroes.vfx.effect.VisualEffect;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.Vector;

public class ChainSlash extends BaseAbility {
    private final SoundEffect activationSound;
    private final SoundEffect hitSound;
    private final VisualEffect waveVisual;

    public ChainSlash(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.activationSound = new SoundEffect(Configs.requireSection(this.config, "visuals.activation_sound"));
        this.hitSound = new SoundEffect(Configs.requireSection(this.config, "visuals.hit_sound"));
        this.waveVisual = new VisualEffect(Configs.requireSection(this.config, "visuals.wave_visual"));
    }

    @Override
    public void perform(Hero hero) {
        slash(hero, radius, damage, knockback, -1);
    }

    /** {@code visualRadius} is the ring's radius; negative keeps the one from {@code visuals.wave_visual}. */
    protected final void slash(Hero hero, double radius, double damage, double knockback, double visualRadius) {
        hero.getController().setVelocity(new Vector(0, 0, 0));

        ChainRev.running(hero).ifPresent(rush -> rush.cancelRev(hero));

        activationSound.play(hero.getController().getLocation(), hero.getController());
        waveVisual.play(hero.getController().getCenter(), null, visualRadius);

        LivingEntity self = hero.getController().getEntity();
        Hitbox.sphere(hero.getController().getCenter(), radius)
                .exclude(self)
                .excludeTeammates(self)
                .filter(victim -> PracticeManager.isWithinPracticeBounds(hero, victim.getLocation()))
                .onHit(victim -> {
                    hitSound.play(victim.getEyeLocation(), hero.getController());
                    hit(hero, victim)
                            .damage(damage)
                            .knockback(knockback)
                            .execute();
                })
                .check();
    }
}
