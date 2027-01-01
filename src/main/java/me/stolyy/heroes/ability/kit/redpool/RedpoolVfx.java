package me.stolyy.heroes.ability.kit.redpool;

import me.stolyy.heroes.game.Game;
import me.stolyy.heroes.game.GameManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.util.GameConfigManager;
import me.stolyy.heroes.vfx.cosmetic.CosmeticManager;
import me.stolyy.heroes.vfx.effect.ItemBuilder;
import org.bukkit.Color;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

/** Shared particle palettes, katana item and scoreboard health sync for Redpool's kit. */
final class RedpoolVfx {
    static final Particle.DustOptions BLOOD = new Particle.DustOptions(Color.fromRGB(150, 8, 12), 1.4f);
    static final Particle.DustOptions BLOOD_DARK = new Particle.DustOptions(Color.fromRGB(95, 4, 8), 1.8f);
    static final Particle.DustOptions GOLD = new Particle.DustOptions(Color.fromRGB(255, 200, 40), 1.1f);

    private RedpoolVfx() {}

    /** His katana with the skin he holds. Named after Redpool himself: his test variants have no models of their own. */
    static ItemStack katanaItem(Hero hero) {
        return ItemBuilder.from(Material.STICK)
                .name(GameConfigManager.getMessage("ability.redpool.katana-item"))
                .unbreakable(true)
                .modelData("redpool", "katana", CosmeticManager.resolvedHeldSkin(hero))
                .build();
    }

    static void notifyHealthChanged(LivingEntity entity) {
        if (entity instanceof Player player) {
            Game game = GameManager.getEntityGame(player.getUniqueId());
            if (game != null) {
                game.onHealthChanged(player);
            }
        }
    }
}
