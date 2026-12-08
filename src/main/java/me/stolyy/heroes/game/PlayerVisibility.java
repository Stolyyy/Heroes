package me.stolyy.heroes.game;

import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.physics.Interactions;
import me.stolyy.heroes.vfx.glow.TeamGlow;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

/**
 * Per-viewer player hiding and Citizens bot tab-list scoping. Keeps matches isolated so
 * spectators, combatants, and respawners only see participants permitted by their game.
 */
public final class PlayerVisibility {

    private PlayerVisibility() {}

    /** Re-evaluates bidirectional visibility for {@code player} and all game bot tab listings. */
    public static void refreshVisibility(Player player) {
        // Bukkit refuses show/hide calls from a disabled plugin, and has already dropped every hide it made.
        if (!Heroes.getInstance().isEnabled()) return;
        if (!Interactions.isRealPlayer(player)) {
            // Citizens bots are not in Bukkit.getOnlinePlayers(); update every real viewer's
            // visibility and tab listing for this bot instead of calling hide/list on the NPC.
            for (Player viewer : Bukkit.getOnlinePlayers()) {
                if (!Interactions.isRealPlayer(viewer)) continue;
                applyVisibility(viewer, player);
                applyListing(viewer, player);
            }
            return;
        }
        for (Player other : Bukkit.getOnlinePlayers()) {
            if (other.equals(player)) continue;
            applyVisibility(player, other);
            applyVisibility(other, player);
        }
        // Citizens bots are absent from getOnlinePlayers(), so re-evaluate both visibility and
        // tab listing against every live game's bots (including WAITING custom lobbies).
        for (Game game : GameManager.getLiveGames()) {
            for (Player botEntity : game.botEntities()) {
                applyVisibility(player, botEntity);
                applyListing(player, botEntity);
            }
        }
    }

    /** Re-applies the tab-listing rule for one bot against every real online player. */
    public static void refreshBotListing(Player botEntity) {
        for (Player viewer : Bukkit.getOnlinePlayers()) {
            if (!Interactions.isRealPlayer(viewer)) continue;
            applyListing(viewer, botEntity);
        }
    }

    /** Refreshes team outline packets outside the WAITING lobby phase. */
    public static void refreshGlow(Game game) {
        if (game.gameState() == GameState.WAITING) return;
        TeamGlow.refreshTeams(game);
    }

    private static void applyListing(Player viewer, Player botEntity) {
        Game viewerGame = GameManager.getPlayerGame(viewer);
        boolean sameGame = viewerGame != null
                && viewerGame == GameManager.getEntityGame(botEntity.getUniqueId());
        if (sameGame && viewer.canSee(botEntity)) {
            viewer.listPlayer(botEntity);
        } else {
            viewer.unlistPlayer(botEntity);
        }
    }

    private static void applyVisibility(Player viewer, Player target) {
        if (canSee(viewer, target)) viewer.showPlayer(Heroes.getInstance(), target);
        else viewer.hidePlayer(Heroes.getInstance(), target);
    }

    private static boolean canSee(Player viewer, Player target) {
        Game viewerGame = GameManager.getPlayerGame(viewer);
        Game targetGame = GameManager.getPlayerGame(target);
        if (viewerGame != targetGame) {
            // Lobby viewers keep real players in active matches shown (different world, so no entity renders)
            // so tab entries, mode glyphs, and player-list order flow through the normal server path.
            return viewerGame == null
                    && targetGame != null
                    && Interactions.isRealPlayer(target)
                    && GameManager.getActiveGames().contains(targetGame)
                    && !viewer.getWorld().equals(target.getWorld());
        }
        if (viewerGame == null) return true;
        return !hiddenWhileRespawning(viewerGame, viewer, target);
    }

    private static boolean hiddenWhileRespawning(Game game, Player viewer, Player target) {
        if (!game.isRespawning(target.getUniqueId())) return false;
        if (!TeamGlow.isRespawnGlowEnabled()) return true;
        Team viewerTeam = game.playerTeam(viewer.getUniqueId());
        return viewerTeam == null || !viewerTeam.equals(game.playerTeam(target.getUniqueId()));
    }
}
