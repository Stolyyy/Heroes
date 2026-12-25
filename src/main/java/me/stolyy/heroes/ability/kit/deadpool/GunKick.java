package me.stolyy.heroes.ability.kit.deadpool;

import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.physics.WallDetection;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.Vector;

/**
 * Gun Kick (SNEAK passive) - his recovery. Shift fires both deagles at once (one bullet down each lane) and the
 * kick throws him hard the other way: {@code kick} opposite where he's aiming, plus {@code kick_lift} - aim at the
 * floor and it launches him up. {@code air_uses} per trip through the air (0 = no limit), refilled on landing.
 * Not as a head (no guns), not mid-chimichanga, and in hold-Shift wall-grab mode Shift against a wall is a grab.
 */
public class GunKick extends BaseAbility {
    private final double kick, kickLift;
    private final int airUses;
    private final SoundEffect kickSound;
    private int usedInAir;

    public GunKick(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.kick = Configs.requireDouble(this.config, "kick");
        this.kickLift = Configs.requireDouble(this.config, "kick_lift");
        this.airUses = Math.max(0, Configs.requireInt(this.config, "air_uses"));
        this.kickSound = SoundEffect.optional(this.config, "visuals.kick_sound");
    }

    private boolean airborne(Hero hero) {
        LivingEntity self = hero.getController() != null ? hero.getController().getEntity() : null;
        return self != null && !WallDetection.isGrounded(self);
    }

    @Override
    protected boolean canUse(Hero hero) {
        if (NotDeadYet.of(hero).map(NotDeadYet::isHeadless).orElse(false)) return false;
        if (hero.findAbility(DeadpoolUlt.class).map(DeadpoolUlt::katanasOut).orElse(false)) return false; // Shift blocks with the katanas
        if (RedpoolStance.katanas(hero)) return false; // no guns in his hands
        if (hero.getMobility() instanceof DeadpoolParkour parkour && parkour.shiftGrabs(hero)) return false;
        if (airUses > 0 && airborne(hero) && usedInAir >= airUses) {
            hero.getController().sendActionBar(Component.text("Land first - one Gun Kick per jump", NamedTextColor.GRAY));
            return false;
        }
        return true;
    }

    @Override
    public void perform(Hero hero) {
        Controller c = hero.getController();
        TwinDeagles guns = hero.findAbility(TwinDeagles.class).orElse(null);
        if (guns == null || !guns.fireBoth(hero)) {
            resolveMissCooldown(); // no guns to fire - nothing spent
            return;
        }
        if (airborne(hero)) usedInAir++;
        // The kick: hard the other way from where he's aiming.
        Location eye = c.getEyeLocation();
        Vector look = eye.getDirection().normalize();
        Vector launch = look.clone().multiply(-kick);
        launch.setY(launch.getY() + kickLift);
        c.setVelocity(launch);
        c.setFallDistance(0);
        kickSound.play(eye, c);
        eye.getWorld().spawnParticle(Particle.CLOUD, c.getLocation().add(0, 0.5, 0), 10, 0.3, 0.2, 0.3, 0.06);
    }

    @Override
    protected void onTick(Hero hero) {
        if (usedInAir > 0 && !airborne(hero)) usedInAir = 0; // landed: it's back
    }

    @Override
    public void onDeath(Hero hero) {
        super.onDeath(hero);
        usedInAir = 0;
    }
}
