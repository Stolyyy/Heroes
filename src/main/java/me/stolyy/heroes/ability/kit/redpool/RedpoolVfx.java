package me.stolyy.heroes.ability.kit.redpool;

import me.stolyy.heroes.game.Game;
import me.stolyy.heroes.game.GameManager;
import org.bukkit.Color;
import org.bukkit.Particle;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;

/** Shared particle palettes and scoreboard health sync for Redpool's kit. */
final class RedpoolVfx {
    static final Particle.DustOptions BLOOD = new Particle.DustOptions(Color.fromRGB(150, 8, 12), 1.4f);
    static final Particle.DustOptions BLOOD_DARK = new Particle.DustOptions(Color.fromRGB(95, 4, 8), 1.8f);
    static final Particle.DustOptions GOLD = new Particle.DustOptions(Color.fromRGB(255, 200, 40), 1.1f);

    private RedpoolVfx() {}

    static void notifyHealthChanged(LivingEntity entity) {
        if (entity instanceof Player player) {
            Game game = GameManager.getEntityGame(player.getUniqueId());
            if (game != null) {
                game.onHealthChanged(player);
            }
        }
    }
}
