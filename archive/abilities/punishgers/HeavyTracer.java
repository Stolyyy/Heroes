package me.stolyy.heroes.ability.kit.punishgers;

import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import me.stolyy.heroes.vfx.effect.VisualEffect;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.Vector;

/**
 * Punishgers' passive ({@code type: heavytracer}): counts landed minigun hits within the current
 * clip (non-consecutive, resets on reload). Every {@code hits_per_tracer} hits automatically fires
 * a punchy Heavy Tracer Round with bonus damage, knockback, tracer beam, and audio feedback.
 */
public class HeavyTracer extends BaseAbility {
    private final int hitsPerTracer;
    private final double bonusDamage;
    private final double bonusKnockback;
    private final double beamSpacing;
    private final SoundEffect tracerSound;
    private final VisualEffect beamVisual;
    private final VisualEffect hitVisual;

    private int clipHits = 0;

    public HeavyTracer(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.hitsPerTracer = Configs.requireInt(this.config, "hits_per_tracer");
        this.bonusDamage = Configs.requireDouble(this.config, "bonus_damage");
        this.bonusKnockback = Configs.requireDouble(this.config, "bonus_knockback");
        this.beamSpacing = Configs.requireDouble(this.config, "visuals.beam_spacing");
        if (hitsPerTracer <= 0 || beamSpacing <= 0) {
            throw new IllegalStateException("HeavyTracer requires positive hits_per_tracer and visuals.beam_spacing");
        }
        this.tracerSound = SoundEffect.optional(this.config, "visuals.tracer_sound");
        this.beamVisual = VisualEffect.optional(this.config, "visuals.beam_visual");
        this.hitVisual = VisualEffect.optional(this.config, "visuals.hit_visual");
    }

    void onClipReloaded() {
        clipHits = 0;
    }

    void onMinigunHit(Hero attacker, LivingEntity victim, Location hitLoc, Vector direction) {
        clipHits++;
        if (clipHits % hitsPerTracer != 0) return;

        Location start = attacker.getController().getEyeLocation();
        double dist = start.distance(hitLoc);
        Vector dir = direction.clone().normalize();
        String skinId = attacker.getSkin().getId();
        for (double d = beamSpacing; d <= dist; d += beamSpacing) {
            beamVisual.play(start.clone().add(dir.clone().multiply(d)), dir, skinId);
        }
        tracerSound.play(start, attacker.getController());
        hitVisual.play(hitLoc, dir, skinId);

        hit(attacker, victim)
                .damage(bonusDamage)
                .knockback(bonusKnockback)
                .direction(dir)
                .execute();
    }

    @Override
    public void perform(Hero hero) {}

    @Override
    public void onDeath(Hero hero) {
        super.onDeath(hero);
        clipHits = 0;
    }

    @Override
    public void onOwnerLost(Hero hero) {
        super.onOwnerLost(hero);
        clipHits = 0;
    }
}
