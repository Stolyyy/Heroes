package me.stolyy.heroes.ability.kit.punishgers;

import me.stolyy.heroes.ability.AbilityType;
import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.ability.template.Hazard;
import me.stolyy.heroes.ability.template.Projectile;
import me.stolyy.heroes.ability.template.ProteanAbility;
import me.stolyy.heroes.game.PracticeArena;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.mechanics.StatusEffects;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.physics.Interactions;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.ParticleBuilder;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.jetbrains.annotations.Nullable;

public class PunishgersSecondary extends ProteanAbility {
    @FunctionalInterface
    private interface GrenadeLanding {
        void onLand(Hero hero, Location loc, @Nullable LivingEntity directVictim);
    }

    private final Hazard molotovHazard;

    private final double stunRadius;
    private final double stunLaunchKnockback;
    private final StatusEffects.Spec stunStatus;
    private final long blindnessMs;
    private final long nauseaMs;
    private final AreaDisc stunArea;
    private final SoundEffect stunHitSound;

    private PunishgersWeapon weapon;

    public PunishgersSecondary(ConfigurationSection config, HeroSkin skin) {
        super(config, skin, true);
        ConfigurationSection formsSection = Configs.requireSection(this.config, "forms");
        ConfigurationSection molotovConfig = Configs.requireSection(formsSection, "molotov");
        ConfigurationSection stunConfig = Configs.requireSection(formsSection, "stun");

        this.molotovHazard = new Hazard(Configs.requireSection(molotovConfig, "hazard"), this);

        this.stunRadius = Configs.requireDouble(stunConfig, "effect_radius");
        this.stunLaunchKnockback = Configs.requireDouble(stunConfig, "launch_knockback");
        this.stunStatus = StatusEffects.Spec.fromConfig(stunConfig);
        this.blindnessMs = Configs.requireLong(stunConfig, "blindness_ms");
        this.nauseaMs = Configs.requireLong(stunConfig, "nausea_ms");
        this.stunArea = new AreaDisc(stunConfig);
        this.stunHitSound = new SoundEffect(Configs.requireSection(stunConfig, "visuals.effect_hit_sound"));

        loadForms(skin);
    }

    @Override
    protected BaseAbility createForm(String key, ConfigurationSection section, HeroSkin skin) {
        return switch (key) {
            case "molotov" -> new GrenadeProjectile(section, skin, (h, loc, victim) -> molotovHazard.spawn(h, loc));
            case "stun" -> new GrenadeProjectile(section, skin, this::detonateStun);
            default -> super.createForm(key, section, skin);
        };
    }

    @Override
    public void initialize(Hero hero) {
        super.initialize(hero);
        this.weapon = hero.findAbility(PunishgersWeapon.class).orElse(null);
    }

    @Override
    protected boolean canUse(Hero hero) {
        return (weapon == null || !weapon.isSwapping()) && super.canUse(hero);
    }

    @Override
    protected void onCompositeTick(Hero hero) {
        molotovHazard.tick();
    }

    @Override
    protected void onCompositeOwnerLost(Hero hero) {
        super.onCompositeOwnerLost(hero);
        molotovHazard.clear();
        StatusEffects.removeAllFrom(this);
    }

    private void detonateStun(Hero owner, Location center, @Nullable LivingEntity directHitVictim) {
        PracticeArena arena = PracticeManager.practiceArenaOf(owner);
        if (arena != null && !arena.contains(center)) return;

        double visualRadius = arena != null
                ? Math.min(stunRadius, arena.maxRadiusInsideXZ(center))
                : stunRadius;
        if (visualRadius > 0) stunArea.play(center, visualRadius);

        LivingEntity self = owner.getController().getEntity();
        Hitbox.sphere(center, stunRadius)
                .exclude(self)
                .excludeTeammates(self)
                .filter(victim -> arena == null || arena.contains(victim.getLocation()))
                .onHit(victim -> {
                    stunHitSound.play(victim.getEyeLocation(), owner.getController());
                    if (!victim.equals(directHitVictim)) owner.triggerAbilityHit(this, victim);
                    Interactions.on(self, victim)
                            .verticalKnockback(stunLaunchKnockback)
                            .staticKnockback()
                            .execute();
                    if (blindnessMs > 0) {
                        victim.addPotionEffect(new PotionEffect(PotionEffectType.BLINDNESS,
                                Math.max(1, (int) (blindnessMs / 50)), 0, false, false, false));
                    }
                    if (nauseaMs > 0) {
                        victim.addPotionEffect(new PotionEffect(PotionEffectType.NAUSEA,
                                Math.max(1, (int) (nauseaMs / 50)), 0, false, false, false));
                    }
                    StatusEffects.applyTo(victim, stunStatus, this, owner, null);
                })
                .check();
    }

    /** A filled particle disc for a grenade's area of effect, configured by the grenade's {@code area_*} keys. */
    private static class AreaDisc {
        private final ParticleBuilder particle;
        private final double ringSpacing;
        private final int pointsPerBlock;
        private final double jitter;

        AreaDisc(ConfigurationSection grenade) {
            ConfigurationSection visual = Configs.requireSection(grenade, "visuals.area_visual");
            this.particle = ParticleBuilder.of(Particle.valueOf(Configs.requireString(visual, "particle").toUpperCase()));
            this.ringSpacing = Configs.requireDouble(grenade, "area_ring_spacing");
            this.pointsPerBlock = Configs.requireInt(grenade, "area_points_per_block");
            this.jitter = Configs.requireDouble(grenade, "area_jitter");
        }

        void play(Location center, double radius) {
            particle.disc(center, radius, ringSpacing, pointsPerBlock, jitter);
        }
    }

    private class GrenadeProjectile extends Projectile {
        private final GrenadeLanding landing;

        GrenadeProjectile(ConfigurationSection config, HeroSkin skin, GrenadeLanding landing) {
            super(config, skin, AbilityType.SECONDARY);
            this.landing = landing;
        }

        @Override
        protected void applyHitStatus(Hero attacker, LivingEntity victim) {
            // Stun status is applied to the entire blast sphere in detonateStun(), not on direct contact.
        }

        @Override
        protected void applyInteraction(Hero attacker, LivingEntity victim, Location hitLoc) {
            attacker.triggerAbilityHit(this, victim);
        }

        @Override
        protected void onImpact(Hero hero, Location location, @Nullable LivingEntity victim, ImpactCause cause) {
            landing.onLand(hero, victim != null ? victim.getLocation() : location, victim);
        }
    }
}
