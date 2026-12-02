package me.stolyy.heroes.ability.kit.deadpool;

import io.papermc.paper.datacomponent.DataComponentTypes;
import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.CosmeticManager;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.ItemBuilder;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.ItemStack;

import java.util.Map;

/**
 * Stance (SWAP passive, F): Redpool switches between his twin deagles and his two katanas. Every other slot asks
 * {@link #katanas(Hero)} which one is out:
 * <ul>
 *   <li>Primary - {@link TwinDeagles}, or {@link KatanaDash} (dash, then a window to dash again)</li>
 *   <li>Secondary - {@link StickyGrenade}, or {@link ThroughMyself} ({@link RedpoolSecondary} picks)</li>
 *   <li>Ult - {@link NotDeadYet}, or {@link Kebab} ({@link RedpoolUlt} picks)</li>
 * </ul>
 * He can't swap mid-ult or while he's just a head. Death puts the guns back in his hands.
 */
public class RedpoolStance extends BaseAbility {
    private final String katanaTexture;
    private final SoundEffect drawSound, holsterSound;
    private boolean katanas;
    private int age;

    public RedpoolStance(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.katanaTexture = Configs.requireString(this.config, "katana_texture");
        this.drawSound = SoundEffect.optional(this.config, "visuals.katana_sound");
        this.holsterSound = SoundEffect.optional(this.config, "visuals.guns_sound");
    }

    /** True while the katanas are out. */
    public static boolean katanas(Hero hero) {
        return hero.findAbility(RedpoolStance.class).map(s -> s.katanas).orElse(false);
    }

    String katanaTexture() {
        return katanaTexture;
    }

    @Override
    protected boolean canUse(Hero hero) {
        if (NotDeadYet.of(hero).map(n -> n.isHeadless() || n.isActive() || n.isWindingUp()).orElse(false)) return false;
        return hero.findAbility(RedpoolUlt.class).map(u -> !u.busy()).orElse(true);
    }

    @Override
    public void perform(Hero hero) {
        katanas = !katanas;
        Controller c = hero.getController();
        if (c == null) return;
        if (katanas) {
            showKatanas(hero);
            drawSound.play(c.getLocation(), c);
            c.sendActionBar(Component.text("KATANAS", NamedTextColor.RED).decorate(TextDecoration.BOLD));
        } else {
            showGuns(hero);
            holsterSound.play(c.getLocation(), c);
            c.sendActionBar(Component.text("DEAGLES", NamedTextColor.GOLD).decorate(TextDecoration.BOLD));
        }
        if (c.getEntity() != null) {
            c.getEntity().getWorld().spawnParticle(Particle.SWEEP_ATTACK, c.getLocation().add(0, 1.1, 0), 1, 0, 0, 0, 0);
        }
        paint(hero);
    }

    private void showGuns(Hero hero) {
        hero.findAbility(TwinDeagles.class).ifPresent(TwinDeagles::resync);
    }

    ItemStack katanaItem(Hero hero) {
        return ItemBuilder.from(Material.STICK)
                .name(Component.text("Katana"))
                .unbreakable(true)
                .modelData(hero.getName(), katanaTexture, CosmeticManager.resolvedHeldSkin(hero))
                .build();
    }

    /** A katana in each hand (the off hand stays empty while {@code offHandEmpty}). */
    void showKatanas(Hero hero) {
        Controller c = hero.getController();
        if (c == null || c.getEntity() == null || hero.isRespawning()) return;
        CosmeticManager.setHeldModel(hero, katanaTexture);
        EntityEquipment eq = c.getEntity().getEquipment();
        if (eq != null) eq.setItemInOffHand(katanaItem(hero));
    }

    @Override
    protected void onTick(Hero hero) {
        age++;
        if (age % 10 != 0) return;
        if (katanas) { // a respawn or regrow rebuilds the hands
            Controller c = hero.getController();
            LivingEntity me = c != null ? c.getEntity() : null;
            EntityEquipment eq = me != null ? me.getEquipment() : null;
            if (eq != null && !hero.isRespawning() && eq.getItemInOffHand().getType() != Material.STICK) showKatanas(hero);
        }
        paint(hero);
    }

    /** The card shows which stance is out. */
    private void paint(Hero hero) {
        Controller c = hero.getController();
        if (c == null || !c.isPlayer()) return;
        for (Map.Entry<Integer, me.stolyy.heroes.ability.Ability> e : CosmeticManager.resolvePassiveSlots(hero).entrySet()) {
            if (e.getValue() != this) continue;
            ItemStack card = c.getInventoryItem(e.getKey());
            if (card == null || card.getType().isAir()) return;
            Component label = Component.text("Stance (F): ", NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false)
                    .append(katanas ? Component.text("Katanas", NamedTextColor.RED).decorate(TextDecoration.BOLD)
                            : Component.text("Deagles", NamedTextColor.GOLD).decorate(TextDecoration.BOLD));
            if (!label.equals(card.getData(DataComponentTypes.CUSTOM_NAME))) card.setData(DataComponentTypes.CUSTOM_NAME, label);
            return;
        }
    }

    @Override
    public void onDeath(Hero hero) {
        super.onDeath(hero);
        if (katanas) {
            katanas = false;
            showGuns(hero);
        }
    }

    @Override
    public void onOwnerLost(Hero hero) {
        super.onOwnerLost(hero);
        katanas = false;
    }
}
