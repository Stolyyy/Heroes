package me.stolyy.heroes.vfx.ui.gui;

import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.game.GameManager;
import me.stolyy.heroes.game.PracticeManager;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.InventoryView;
import org.bukkit.event.player.PlayerDropItemEvent;

public class GUIListener implements Listener {

    @EventHandler
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;

        if (GUIManager.hasOpenGui(player)) {
            GUIManager.handleClick(event);
        } else if (isOrphanedMenu(event.getView())) {
            // One of our menus is on screen with nothing behind it any more: its buttons are not
            // items to take. Shut it instead of letting the click through.
            event.setCancelled(true);
            Bukkit.getScheduler().runTask(Heroes.getInstance(), () -> player.closeInventory());
        } else if (holdsKitItems(player)) {
            event.setCancelled(true);
        }
    }

    /** In a match or practicing: the inventory is the hero's kit and armor, not the player's own items. */
    private static boolean holdsKitItems(Player player) {
        return GameManager.isPlayerInGame(player) || PracticeManager.isPracticing(player);
    }

    private static boolean isOrphanedMenu(InventoryView view) {
        return view.getTopInventory().getHolder(false) instanceof GUI;
    }

    @EventHandler
    public void onInventoryDrag(InventoryDragEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;
        if (GUIManager.hasOpenGui(player) || isOrphanedMenu(event.getView()) || holdsKitItems(player)) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onInventoryClose(InventoryCloseEvent event) {
        if (!(event.getPlayer() instanceof Player)) return;
        GUIManager.handleClose(event);
    }

    @EventHandler
    public void onItemDrop(PlayerDropItemEvent event) {
        if (GUIManager.hasOpenGui(event.getPlayer())) {
            event.setCancelled(true);
        }
    }
}
