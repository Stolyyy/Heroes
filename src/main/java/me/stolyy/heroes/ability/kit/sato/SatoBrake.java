package me.stolyy.heroes.ability.kit.sato;

import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.mechanics.StatusEffects;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import org.bukkit.configuration.ConfigurationSection;
import org.jetbrains.annotations.Nullable;

/**
 * Sato's sneak passive ({@code type: satobrake}, {@code activation: SNEAK}): while sneak is held, the
 * orb he steers is slowed and its time left stands still until it reaches the lifespan cap. Letting go
 * adds the lifespan of one press. A Blurple is only slowed: its time keeps running. The hold follows
 * him to whichever orb he steers, including one fired or merged while sneak is down, and pauses while
 * he cannot use abilities.
 */
public class SatoBrake extends BaseAbility {
    private boolean held;
    /** The orb this hold last acted on. It still gets the press if he stops it before letting go. */
    private @Nullable SatoOrbAbility.OrbInstance heldOrb;

    public SatoBrake(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
    }

    @Override
    protected boolean canUse(Hero hero) {
        return hero.requireAbility(Combinatorics.class).steeredOrb() != null;
    }

    /** Sneak is otherwise read once per tick, which misses a tap or a re-press within one tick. */
    @Override
    public void perform(Hero hero) {
        if (held) release(hero);
        held = true;
    }

    @Override
    protected void onTick(Hero hero) {
        boolean sneaking = hero.getController().isSneaking();
        if (held && !sneaking) release(hero);

        boolean braking = sneaking && !hero.isRespawning()
                && !hero.status().blocks(StatusEffects.Restriction.ABILITIES);
        SatoOrbAbility.OrbInstance steered = hero.requireAbility(Combinatorics.class).steeredOrb();
        if (heldOrb != null && (!braking || heldOrb != steered)) heldOrb.setSlowed(false);
        if (!braking) return;

        held = true;
        if (steered == null) return;
        heldOrb = steered;
        steered.setSlowed(true);
        steered.addLifespan(1);
    }

    private void release(Hero hero) {
        SatoOrbAbility.OrbInstance steered = hero.requireAbility(Combinatorics.class).steeredOrb();
        SatoOrbAbility.OrbInstance target = steered != null ? steered : heldOrb;
        if (target != null) target.addInputLifespan();
        letGo();
    }

    private void letGo() {
        if (heldOrb != null) heldOrb.setSlowed(false);
        heldOrb = null;
        held = false;
    }

    @Override
    public void onDeath(Hero hero) {
        super.onDeath(hero);
        letGo();
    }

    @Override
    public void onOwnerLost(Hero hero) {
        super.onOwnerLost(hero);
        letGo();
    }
}
