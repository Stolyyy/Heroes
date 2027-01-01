package me.stolyy.heroes.ability.kit.flush;

import me.stolyy.heroes.ability.Ammo;
import me.stolyy.heroes.ability.Cooldown;
import me.stolyy.heroes.ability.template.CrouchDash;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.physics.BodyPath;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.Vector;

/**
 * Lightning Dash (PRIMARY, {@code type: lightningdash}): a {@link CrouchDash}, Flush's test alternative to
 * {@link LightningBlitz}. He holds {@code stacks} of them: {@code cooldown} is how long one takes to come back, and
 * {@code stack_gap} the shortest time between two. While {@link AfterimageUlt} is active, an afterimage repeats each dash.
 */
public class LightningDash extends CrouchDash {
    private static final double MIN_ECHO_LENGTH = 0.5;
    private static final double ECHO_POSE_SPACING = 3.0;

    private Location dashStart;

    public LightningDash(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.ammo = new Ammo(Ammo.Mode.STOCK, Configs.requireInt(this.config, "stacks"),
                cooldown.getBaseCooldownDuration(), SoundEffect.NONE);
        this.cooldown = new Cooldown(Math.round(Configs.requireDouble(this.config, "stack_gap") * 1000), 0, 0);
    }

    @Override
    public void perform(Hero hero) {
        dashStart = hero.getController().getLocation();
        super.perform(hero);
    }

    @Override
    protected void onDashEnd(Hero hero) {
        Location end = hero.getController().getLocation();
        if (!end.getWorld().equals(dashStart.getWorld())) return;
        hero.findAbility(AfterimageUlt.class)
                .filter(AfterimageUlt::isActive)
                .ifPresent(ult -> ult.recordDash(hero, dashStart, end));
    }

    /** An afterimage repeating a dash from {@code feet} to {@code end}, both feet positions. */
    void fireEcho(Hero hero, Location feet, Location end, double damageMult) {
        Vector along = end.toVector().subtract(feet.toVector());
        double length = along.length();
        if (length < MIN_ECHO_LENGTH) return;
        Vector direction = along.normalize();
        Controller controller = hero.getController();
        LivingEntity self = controller.getEntity();
        activationSound.play(feet);
        for (LivingEntity victim : Hitbox.box(feet.clone().add(0, BodyPath.HEIGHT / 2, 0), direction,
                        radius * 2, radius * 2, length + radius)
                .exclude(self)
                .excludeTeammates(self)
                .filter(v -> PracticeManager.isWithinPracticeBounds(hero, v.getLocation()))
                .get()) {
            hitSound.play(victim.getEyeLocation(), controller);
            hit(hero, victim)
                    .damage(damage * damageMult)
                    .knockback(knockback * damageMult)
                    .verticalKnockback(verticalKnockback)
                    .direction(direction)
                    .execute();
        }
        int poses = Math.max(2, (int) Math.ceil(length / ECHO_POSE_SPACING));
        for (int i = 1; i <= poses; i++) {
            Location pose = feet.clone().add(direction.clone().multiply(length * i / poses));
            pose.setDirection(direction);
            Afterimage.spawnAt(hero, pose, 6, i % 2 == 0, 6);
            trailVisual.play(pose.clone().add(0, 1, 0), direction, hero.getSkin().getId());
        }
    }
}
