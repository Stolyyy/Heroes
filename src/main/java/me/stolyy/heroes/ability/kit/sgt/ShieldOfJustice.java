package me.stolyy.heroes.ability.kit.sgt;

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

public class ShieldOfJustice extends BaseAbility {
    private final double minKbPitchDeg;
    private final SoundEffect activationSound;
    private final SoundEffect windupSound;
    private final SoundEffect hitSound;
    private final VisualEffect blastVisual;

    public ShieldOfJustice(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.minKbPitchDeg = Configs.requireDouble(this.config, "min_kb_pitch_deg");
        if (!Double.isFinite(minKbPitchDeg) || minKbPitchDeg < -90.0 || minKbPitchDeg > 90.0) {
            throw new IllegalStateException("ShieldOfJustice min_kb_pitch_deg must be in [-90, 90], got " + minKbPitchDeg);
        }
        this.activationSound = SoundEffect.optional(this.config, "visuals.activation_sound");
        this.windupSound = new SoundEffect(Configs.requireSection(this.config, "visuals.windup_sound"));
        this.hitSound = new SoundEffect(Configs.requireSection(this.config, "visuals.hit_sound"));
        this.blastVisual = new VisualEffect(Configs.requireSection(this.config, "visuals.blast_visual"));
    }

    @Override
    protected void onWindupStart(Hero hero) {
        windupSound.play(hero.getController().getLocation(), hero.getController());
    }

    @Override
    public void perform(Hero hero) {
        LivingEntity self = hero.getController().getEntity();
        activationSound.play(hero.getController().getLocation(), hero.getController());
        blastVisual.play(hero.getController().getCenter());

        Hitbox.sphere(hero.getController().getCenter(), radius)
                .exclude(self)
                .excludeTeammates(self)
                .filter(victim -> PracticeManager.isWithinPracticeBounds(hero, victim.getLocation()))
                .onHit(victim -> {
                    hitSound.play(victim.getEyeLocation(), hero.getController());
                    Vector direction = clampKnockbackPitch(
                            victim.getBoundingBox().getCenter().subtract(self.getBoundingBox().getCenter()),
                            self);
                    hit(hero, victim)
                            .damage(damage)
                            .knockback(knockback)
                            .direction(direction)
                            .execute();
                })
                .check();
    }

    private Vector clampKnockbackPitch(Vector direction, LivingEntity self) {
        if (direction.lengthSquared() >= 1e-6) {
            Vector norm = direction.clone().normalize();
            double pitchDeg = Math.toDegrees(Math.asin(Math.max(-1.0, Math.min(1.0, norm.getY()))));
            if (pitchDeg >= minKbPitchDeg) {
                return direction;
            }
        }
        Vector horiz = new Vector(direction.getX(), 0.0, direction.getZ());
        if (horiz.lengthSquared() < 1e-6) {
            double yawRad = Math.toRadians(self.getLocation().getYaw());
            horiz = new Vector(-Math.sin(yawRad), 0.0, Math.cos(yawRad));
        } else {
            horiz.normalize();
        }
        double rad = Math.toRadians(minKbPitchDeg);
        return horiz.multiply(Math.cos(rad)).setY(Math.sin(rad));
    }
}
