package me.stolyy.heroes.ability.kit.deadpool;

import me.stolyy.heroes.ability.template.ActiveAbility;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.physics.VectorUtil;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.util.Vector;

/**
 * Arm-ageddon (Deadpool's ult with the arm rocket in the bag). His healing factor goes into overdrive: for
 * {@code active_duration} he hacks an arm off every {@code fire_interval} and fires it where he's aiming
 * ({@code spread_deg} of wobble), left shoulder, right shoulder, left... Each is the bag's arm rocket with this
 * ult's own numbers ({@code arm.*} - {@code speed}, {@code gravity}, {@code range}, {@code radius}, {@code damage},
 * {@code knockback}, {@code explosion_*}, and {@code puddle_chance}: only some splats leave a slowing puddle).
 * No deagles while it lasts - his arms are busy flying off.
 */
public class ArmAgeddon extends ActiveAbility implements DeadpoolUlt.Picked {
    private final int fireTicks;
    private final double spreadDeg;
    private final BagOfTricks.ArmStats arm;
    private final SoundEffect cutSound, launchSound, quipSound;
    private int activeAge;
    private boolean leftNext;

    public ArmAgeddon(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.fireTicks = Math.max(1, (int) Math.round(Configs.requireDouble(this.config, "fire_interval") * 20));
        this.spreadDeg = Configs.requireDouble(this.config, "spread_deg");
        this.arm = BagOfTricks.ArmStats.parse(Configs.requireSection(this.config, "arm"));
        this.cutSound = SoundEffect.optional(this.config, "visuals.cut_sound");
        this.launchSound = SoundEffect.optional(this.config, "visuals.launch_sound");
        this.quipSound = SoundEffect.optional(this.config, "visuals.quip_sound");
    }

    @Override
    public long ultLengthMs() {
        return windupMs + activeDuration;
    }

    @Override
    protected void onActivate(Hero hero) {
        activeAge = 0;
        leftNext = true;
        Controller c = hero.getController();
        quipSound.play(c.getLocation(), c);
        c.sendTitle(Component.text("ARM-AGEDDON", NamedTextColor.DARK_RED).decorate(TextDecoration.BOLD), Component.empty(), 2, 18, 6);
        hero.findAbility(TwinDeagles.class).ifPresent(TwinDeagles::resync);
    }

    @Override
    protected void onActiveTick(Hero hero) {
        if (activeAge++ % fireTicks != 0) return;
        Controller c = hero.getController();
        BagOfTricks bag = hero.findAbility(BagOfTricks.class).orElse(null);
        if (c == null || c.getEntity() == null || hero.isRespawning() || bag == null) return;
        Location eye = c.getEyeLocation();
        Vector look = eye.getDirection().normalize();
        double yaw = Math.toRadians(eye.getYaw());
        Vector left = new Vector(Math.cos(yaw), 0, Math.sin(yaw)); // his left
        Location shoulder = eye.clone().subtract(0, 0.45, 0).add(left.multiply(leftNext ? 0.35 : -0.35));
        leftNext = !leftNext;
        // The chop - and the fountain.
        World w = shoulder.getWorld();
        w.spawnParticle(Particle.SWEEP_ATTACK, shoulder, 1, 0, 0, 0, 0);
        w.spawnParticle(Particle.DUST, shoulder, 12, 0.15, 0.15, 0.15, 0, BagOfTricks.BLOOD);
        w.spawnParticle(Particle.BLOCK, shoulder, 6, 0.1, 0.1, 0.1, Material.REDSTONE_BLOCK.createBlockData());
        cutSound.play(shoulder, c);
        launchSound.play(shoulder, c);
        Vector dir = VectorUtil.randomSpread(look, spreadDeg);
        bag.launchArm(shoulder.add(dir.clone().multiply(0.6)), dir, arm);
    }

    @Override
    protected void onDeactivate(Hero hero) {
        hero.findAbility(TwinDeagles.class).ifPresent(TwinDeagles::resync); // the arms are back: guns out
    }
}
