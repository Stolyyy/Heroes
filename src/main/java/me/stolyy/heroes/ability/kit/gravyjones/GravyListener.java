package me.stolyy.heroes.ability.kit.gravyjones;

import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;
import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.game.GameManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.HeroManager;
import me.stolyy.heroes.hero.mechanics.StatusEffects;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * Lets players punch Gravy Jones' placed powder kegs. The jab listener cancels attack events at
 * NORMAL priority, so keg interaction boxes register here and are checked at LOWEST priority while
 * respecting ability eligibility, respawn/status restrictions, and the attacker's jab cooldown.
 */
public final class GravyListener implements Listener {
    private static final Map<UUID, Predicate<Player>> punchables = new HashMap<>();

    public static void initialize() {
        Bukkit.getPluginManager().registerEvents(new GravyListener(), Heroes.getInstance());
    }

    public static void clear() {
        punchables.clear();
    }

    public static void register(UUID entity, Predicate<Player> onPunched) {
        punchables.put(entity, onPunched);
    }

    public static void unregister(UUID entity) {
        punchables.remove(entity);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPreAttack(PrePlayerAttackEntityEvent event) {
        Predicate<Player> handler = punchables.get(event.getAttacked().getUniqueId());
        if (handler == null) return;

        Player player = event.getPlayer();
        if (!GameManager.canUseAbility(player)) return;
        Hero hero = HeroManager.getHero(player);
        if (hero == null || hero.isEliminated() || hero.isRespawning()
                || hero.status().blocks(StatusEffects.Restriction.JAB)) {
            return;
        }
        if (!hero.getCombat().isReady()) return;

        if (handler.test(player)) {
            hero.getCombat().consumeCooldown();
            event.setCancelled(true);
        }
    }
}
