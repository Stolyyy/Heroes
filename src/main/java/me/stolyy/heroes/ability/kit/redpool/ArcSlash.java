package me.stolyy.heroes.ability.kit.redpool;

import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.AbstractDisplayBuilder;
import me.stolyy.heroes.vfx.effect.ItemDisplayBuilder;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import me.stolyy.heroes.vfx.effect.VisualEffect;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;

/**
 * Arc Slash ({@code type: arcslash}), after Pokita's old Chain Slash: one cut all the way around him that hits everyone
 * within {@code radius} at once and throws them away from him. The blade going round is only for show.
 */
public class ArcSlash extends BaseAbility {
    private static final int SWEEP_TICKS = 5;
    private static final float BLADE_SCALE = 2.2f;
    /** How far out the blade is held, as a share of the radius. */
    private static final double BLADE_AT = 0.45;
    private static final int SPARKS_PER_TICK = 6;

    private final double verticalKnockback;
    private final SoundEffect slashSound;
    private final SoundEffect hitSound;
    private final VisualEffect hitVisual;

    private @Nullable ItemDisplay blade;
    private int sweepTick;

    public ArcSlash(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.verticalKnockback = Configs.requireDouble(this.config, "vertical_knockback");
        this.slashSound = SoundEffect.optional(this.config, "visuals.slash_sound");
        this.hitSound = SoundEffect.optional(this.config, "visuals.hit_sound");
        this.hitVisual = VisualEffect.optional(this.config, "visuals.hit_visual");
    }

    @Override
    protected boolean canUse(Hero hero) {
        return !NotDeadYet.isHeadless(hero);
    }

    @Override
    public void perform(Hero hero) {
        Controller controller = hero.getController();
        LivingEntity self = controller.getEntity();
        self.swingMainHand();
        slashSound.play(controller.getLocation(), controller);
        removeBlade();
        sweepTick = 0;
        blade = ItemDisplayBuilder.create(bladeAt(controller, 0))
                .item(RedpoolVfx.katanaItem(hero))
                .transformType(ItemDisplay.ItemDisplayTransform.NONE)
                .uprightModel()
                .scale(BLADE_SCALE)
                .oriented(outward(controller, 0), 0)
                .smooth(1, 1)
                .spawn();
        Hitbox.sphere(controller.getCenter(), radius)
                .exclude(self)
                .excludeTeammates(self)
                .checkWalls(true)
                .filter(victim -> PracticeManager.isWithinPracticeBounds(hero, victim.getLocation()))
                .onHit(victim -> {
                    Location chest = victim.getLocation().add(0, victim.getHeight() * 0.6, 0);
                    hitSound.play(chest, controller);
                    hitVisual.play(chest);
                    hit(hero, victim)
                            .damage(damage)
                            .knockback(knockback)
                            .verticalKnockback(verticalKnockback)
                            .fromLocation(controller.getLocation())
                            .execute();
                })
                .check();
    }

    @Override
    protected void onTick(Hero hero) {
        if (blade == null) return;
        if (++sweepTick > SWEEP_TICKS) {
            removeBlade();
            return;
        }
        Controller controller = hero.getController();
        for (int i = 0; i < SPARKS_PER_TICK; i++) {
            double share = (sweepTick - 1 + i / (double) SPARKS_PER_TICK) / SWEEP_TICKS;
            Location edge = controller.getCenter().add(outward(controller, share).multiply(radius * 0.9));
            edge.getWorld().spawnParticle(i % 3 == 0 ? Particle.SWEEP_ATTACK : Particle.CRIT, edge, 1, 0, 0, 0, 0);
        }
        double share = sweepTick / (double) SWEEP_TICKS;
        AbstractDisplayBuilder.follow(blade, bladeAt(controller, share), outward(controller, share), 0);
    }

    private Location bladeAt(Controller controller, double share) {
        return controller.getCenter().add(outward(controller, share).multiply(radius * BLADE_AT));
    }

    /** Level, {@code share} of the way around him, starting where he looks. */
    private static Vector outward(Controller controller, double share) {
        double yaw = Math.toRadians(controller.getLocation().getYaw()) + share * 2 * Math.PI;
        return new Vector(-Math.sin(yaw), 0, Math.cos(yaw));
    }

    private void removeBlade() {
        if (blade != null) blade.remove();
        blade = null;
    }

    @Override
    public void onDeath(Hero hero) {
        super.onDeath(hero);
        removeBlade();
    }

    @Override
    public void onOwnerLost(Hero hero) {
        super.onOwnerLost(hero);
        removeBlade();
    }
}
