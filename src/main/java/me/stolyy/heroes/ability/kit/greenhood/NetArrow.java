package me.stolyy.heroes.ability.kit.greenhood;

import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.game.SpawnProtection;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.mechanics.StatusEffects;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import me.stolyy.heroes.vfx.effect.VisualEffect;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.Vector;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

public class NetArrow extends BaseAbility implements ArmedShot {
    private final double netRadius;
    private final double minForce;
    private final double forceMultiplier;
    private final StatusEffects.Spec status;
    private final SoundEffect activationSound;
    private final SoundEffect explosionSound;
    private final SoundEffect hitSound;
    private final VisualEffect explosionVisual;

    private boolean armed;
    private final Set<UUID> liveArrows = new HashSet<>();

    public NetArrow(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.netRadius = Configs.requireDouble(this.config, "net_radius");
        this.minForce = Configs.requireDouble(this.config, "min_force");
        this.forceMultiplier = Configs.requireDouble(this.config, "force_multiplier");
        this.status = StatusEffects.Spec.fromConfig(this.config);
        this.activationSound = new SoundEffect(Configs.requireSection(this.config, "visuals.activation_sound"));
        this.explosionSound = new SoundEffect(Configs.requireSection(this.config, "visuals.explosion_sound"));
        this.hitSound = new SoundEffect(Configs.requireSection(this.config, "visuals.hit_sound"));
        this.explosionVisual = new VisualEffect(Configs.requireSection(this.config, "visuals.explosion_visual"));
    }

    @Override
    public boolean isArmed() {
        return armed;
    }

    @Override
    public void disarm() {
        armed = false;
    }

    @Override
    public boolean hasPriority() {
        return true;
    }

    @Override
    public void perform(Hero hero) {
        armed = true;
        activationSound.play(hero.getController().getLocation(), hero.getController());
        hero.getController().sendActionBar(Component.text("Net arrow — next shot", NamedTextColor.GREEN));
    }

    @Override
    public boolean fireFromBow(Hero hero, GreenHoodBow bow, AbstractArrow arrow, Vector aim, Vector carried,
                               double charge, int overchargeTicks, double force) {
        armed = false;
        liveArrows.add(arrow.getUniqueId());
        double speed = bow.launchSpeed(force, minForce, forceMultiplier);
        bow.launch(arrow, aim, speed, carried, new ArrowShot() {
            @Override
            public void onEntityHit(Hero h, LivingEntity victim, AbstractArrow a) {
                Location contact = a.getLocation();
                a.remove();
                if (liveArrows.remove(a.getUniqueId())) {
                    detonate(h, contact);
                }
            }

            @Override
            public void onGroundHit(Hero h, AbstractArrow a) {
                Location contact = a.getLocation();
                a.remove();
                if (liveArrows.remove(a.getUniqueId())) {
                    detonate(h, contact);
                }
            }
        });
        return true;
    }

    private void detonate(Hero hero, Location contact) {
        if (!PracticeManager.isWithinPracticeBounds(hero, contact)) return;
        explosionSound.play(contact, hero.getController());
        explosionVisual.play(contact);

        LivingEntity self = hero.getController().getEntity();
        Hitbox.sphere(contact, netRadius)
                .exclude(self)
                .excludeTeammates(self)
                .filter(victim -> PracticeManager.isWithinPracticeBounds(hero, victim.getLocation()))
                .onHit(victim -> {
                    if (SpawnProtection.isProtected(victim)) return;
                    hitSound.play(victim.getEyeLocation(), hero.getController());
                    hit(hero, victim)
                            .damage(damage)
                            .knockback(knockback)
                            .fromLocation(contact)
                            .execute();
                    StatusEffects.applyTo(victim, status, this, hero, null);
                })
                .check();
    }

    @Override
    public void onDeath(Hero hero) {
        disarm();
        liveArrows.clear();
        StatusEffects.removeAllFrom(this);
        super.onDeath(hero);
    }

    @Override
    public void onOwnerLost(Hero hero) {
        disarm();
        liveArrows.clear();
        StatusEffects.removeAllFrom(this);
        super.onOwnerLost(hero);
    }
}
