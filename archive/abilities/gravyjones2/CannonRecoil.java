package me.stolyy.heroes.ability.kit.gravyjones2;

import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import me.stolyy.heroes.vfx.effect.VisualEffect;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.util.Vector;

/**
 * Gravy Jones 2's energy-based movement passive ({@code type: cannonrecoil}, {@code activation: SWAP}):
 * briefly stalls Gravy Jones while loading a cannon behind him, then fires it opposite his aim to
 * propel him forward/upward.
 */
public class CannonRecoil extends BaseAbility {
    private final int stallTicks;
    private final double stallGravityMult;
    private final double recoilSpeed;
    private final double recoilMinY;
    private final SoundEffect loadSound;
    private final SoundEffect fireSound;
    private final VisualEffect loadVisual;
    private final VisualEffect blastVisual;

    private int stallTicksLeft = 0;

    public CannonRecoil(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.stallTicks = Configs.requireInt(this.config, "stall_ticks");
        this.stallGravityMult = Configs.requireDouble(this.config, "stall_gravity_mult");
        this.recoilSpeed = Configs.requireDouble(this.config, "recoil_speed");
        this.recoilMinY = Configs.requireDouble(this.config, "recoil_min_y");
        if (stallTicks <= 0) {
            throw new IllegalStateException("CannonRecoil stall_ticks must be > 0, got " + stallTicks);
        }
        this.loadSound = SoundEffect.optional(this.config, "visuals.load_sound");
        this.fireSound = SoundEffect.optional(this.config, "visuals.fire_sound");
        this.loadVisual = VisualEffect.optional(this.config, "visuals.load_visual");
        this.blastVisual = VisualEffect.optional(this.config, "visuals.blast_visual");
    }

    @Override
    protected boolean canUse(Hero hero) {
        return stallTicksLeft <= 0 && super.canUse(hero);
    }

    @Override
    public void perform(Hero hero) {
        Controller c = hero.getController();
        stallTicksLeft = stallTicks;
        c.setVelocity(c.getVelocity().multiply(0.15));
        hero.getAttributes().addGravityMultiplier(c, this, stallGravityMult);
        loadSound.play(c.getLocation(), c);
        loadVisual.play(c.getCenter(), c.getEyeLocation().getDirection(), hero.getSkin().getId());
    }

    @Override
    protected void onTick(Hero hero) {
        if (stallTicksLeft <= 0) return;
        Controller c = hero.getController();
        if (c == null || hero.isRespawning() || hero.isEliminated()) {
            clearStall(hero);
            return;
        }
        if (--stallTicksLeft > 0) {
            Vector v = c.getVelocity();
            c.setVelocity(new Vector(v.getX() * 0.4, Math.max(-0.04, v.getY() * 0.4), v.getZ() * 0.4));
            return;
        }
        clearStall(hero);
        fireRecoil(hero, c);
    }

    private void fireRecoil(Hero hero, Controller c) {
        Location eye = c.getEyeLocation();
        Vector aim = eye.getDirection().normalize();
        // Fires a cannon behind Gravy along -aim (so looking where you want to fly, or aiming down-back, launches cleanly).
        // Wait: "fires it behind him to boost himself" — launches ALONG your aim direction, cannon blast spawns behind you!
        Vector launch = aim.clone().multiply(recoilSpeed);
        if (launch.getY() < recoilMinY) {
            launch.setY(recoilMinY);
        }
        c.setVelocity(launch);
        c.setFallDistance(0f);

        Location behind = c.getCenter().subtract(aim.clone().multiply(0.8));
        fireSound.play(behind, c);
        blastVisual.play(behind, aim.clone().multiply(-1), hero.getSkin().getId());
    }

    private void clearStall(Hero hero) {
        stallTicksLeft = 0;
        if (hero.getController() != null) {
            hero.getAttributes().removeGravityModifier(hero.getController(), this);
        }
    }

    @Override
    public void onDeath(Hero hero) {
        clearStall(hero);
        super.onDeath(hero);
    }

    @Override
    public void onOwnerLost(Hero hero) {
        clearStall(hero);
        super.onOwnerLost(hero);
    }
}
