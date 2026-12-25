package me.stolyy.heroes.vfx.ui.gui;

import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.game.GameManager;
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
        } else if (GameManager.isPlayerInGame(player)) {
            event.setCancelled(true);
        }
    }

    private static boolean isOrphanedMenu(InventoryView view) {
        return view.getTopInventory().getHolder(false) instanceof GUI;
    }

    @EventHandler
    public void onInventoryDrag(InventoryDragEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;
        if (GUIManager.hasOpenGui(player) || isOrphanedMenu(event.getView()) || GameManager.isPlayerInGame(player)) {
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
