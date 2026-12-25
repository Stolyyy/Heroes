package me.stolyy.heroes.command.admin;

import me.stolyy.heroes.command.HeroesCommand;
import me.stolyy.heroes.command.TabComplete;
import me.stolyy.heroes.game.map.GameMap;
import me.stolyy.heroes.game.map.GameMapManager;
import me.stolyy.heroes.game.map.MapAdmin;
import me.stolyy.heroes.game.map.WorldInstances;
import me.stolyy.heroes.vfx.ui.ChatPanel;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.permissions.Permission;
import org.bukkit.permissions.PermissionDefault;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

public class MapAdminCommand extends HeroesCommand {
    public MapAdminCommand() {
        super("mapadmin", "Admin command for managing game maps",
                "/mapadmin <list|create|edit|save|set|get|reload> [name] [property] [index]",
                List.of("ma", "maps", "editmap", "editmaps", "managemaps"), "heroes.mapadmin", true);
    }

    @Override
    public List<String> extraPermissions() {
        return List.of("heroes.mapadmin.map.*", "heroes.mapadmin.create");
    }

    @Override
    protected void execute(Player player, String[] args) {
        if (args.length == 0) {
            sendUsage(player);
            return;
        }

        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "list" -> handleListCommand(player);
            case "create" -> handleCreateCommand(player, args);
            case "edit" -> handleEditCommand(player, args);
            case "save" -> handleSaveCommand(player);
            case "get" -> handleGetCommand(player, args);
            case "set" -> handleSetCommand(player, args);
            case "reload" -> handleReloadCommand(player);
            default -> sendUsage(player);
        }
    }

    private void handleListCommand(Player player) {
        List<String> maps = GameMapManager.getAllMapNames();
        player.sendMessage(ChatPanel.header("Maps (" + maps.size() + ")"));
        player.sendMessage(ChatPanel.row("Click to edit", maps.stream()
                .map(name -> canEditMap(player, name)
                        ? ChatPanel.link(Component.text(name, NamedTextColor.WHITE), "/mapadmin edit " + name)
                        : Component.text(name, NamedTextColor.DARK_GRAY))
                .toList()));
    }

    // Creates a brand-new map: starter yml (empty supported-modes — /mappool controls entry into
    // rotation), then straight into a freshly generated void template world with a starting
    // platform. Own node, op-default: ops create the shell, then grant the mapper
    // heroes.mapadmin.map.<name> to build it.
    private void handleCreateCommand(Player player, String[] args) {
        if (!player.hasPermission("heroes.mapadmin.create")) {
            player.sendMessage(Component.text("You don't have permission to create maps.", NamedTextColor.RED));
            return;
        }
        if (args.length < 2) {
            player.sendMessage(ChatPanel.usage("/mapadmin create <name>"));
            return;
        }
        String name = args[1];
        if (!name.matches("[A-Za-z0-9_]+")) {
            player.sendMessage(Component.text("Map names must be alphanumeric/underscore (it becomes the file, world folder and permission node).", NamedTextColor.RED));
            return;
        }
        WorldInstances.whenIdle(() -> createAndEnter(player, name));
    }

    private void createAndEnter(Player player, String name) {
        if (!player.isOnline()) return;
        if (MapAdmin.mapConfigFile(name) != null) {
            player.sendMessage(Component.text("A map with that name already exists.", NamedTextColor.RED));
            return;
        }

        World world;
        try {
            world = MapAdmin.createMap(name);
        } catch (IllegalStateException e) {
            player.sendMessage(Component.text(e.getMessage(), NamedTextColor.RED));
            return;
        }

        player.teleport(world.getSpawnLocation());
        player.setGameMode(GameMode.CREATIVE);
        player.setAllowFlight(true);
        player.setFlying(true);
        player.sendMessage(Component.text("Created map '" + name + "' — build away. Configure with /ma set, then /ma save.", NamedTextColor.GREEN));
        player.sendMessage(Component.text("It joins no pools until /mappool <mode> add " + name
                + "; grant builders " + MapAdmin.mapPermissionNode(name) + ".", NamedTextColor.GRAY));
    }

    private void handleEditCommand(Player player, String[] args) {
        if (args.length < 2) {
            player.sendMessage(ChatPanel.usage("/mapadmin edit <mapName>"));
            return;
        }
        if (deniedForMap(player, args[1])) return;
        WorldInstances.whenIdle(() -> {
            if (!player.isOnline()) return;
            World worldToEdit = MapAdmin.loadTemplateForEditing(args[1]);
            if (worldToEdit != null) {
                player.teleport(worldToEdit.getSpawnLocation());
                player.setGameMode(GameMode.CREATIVE);
                player.sendMessage(Component.text("Now editing template: " + args[1], NamedTextColor.GREEN));
            } else {
                player.sendMessage(Component.text("Map not found.", NamedTextColor.RED));
            }
        });
    }

    private void handleSaveCommand(Player player) {
        if (!player.getWorld().getName().startsWith(MapAdmin.TEMPLATES_PREFIX)) {
            player.sendMessage(Component.text("You are not in a template world.", NamedTextColor.RED));
            return;
        }
        GameMap map = MapAdmin.templateByWorld(player.getWorld());
        if (map == null) {
            player.sendMessage(Component.text("No configured map matches template world: " + player.getWorld().getName(), NamedTextColor.RED));
            return;
        }
        if (deniedForMap(player, map.name())) return;
        MapAdmin.saveTemplateWorld(player.getWorld());
        player.sendMessage(Component.text("World saved. Teleporting to lobby.", NamedTextColor.GREEN));
    }

    private void handleGetCommand(Player player, String[] args) {
        if (args.length < 3) {
            player.sendMessage(ChatPanel.usage("/mapadmin get <mapName> <property> [index]"));
            return;
        }
        if (deniedForMap(player, args[1])) return;
        int getIndex = -1;
        if (args.length > 3) {
            try {
                getIndex = Integer.parseInt(args[3]);
            } catch (NumberFormatException e) {
                player.sendMessage(Component.text("Invalid index: '" + args[3] + "' is not a number.", NamedTextColor.RED));
                return;
            }
        }
        String propertyValue = MapAdmin.getMapProperty(args[1], args[2], getIndex);
        player.sendMessage(ChatPanel.row(args[2], ChatPanel.value(propertyValue, NamedTextColor.WHITE)));
    }

    private void handleSetCommand(Player player, String[] args) {
        if (args.length < 3) {
            player.sendMessage(ChatPanel.usage("/mapadmin set <mapName> <property> [args...]"));
            return;
        }
        if (deniedForMap(player, args[1])) return;
        MapAdmin.updateMapConfig(player, args[1], args);
    }

    private void handleReloadCommand(Player player) {
        GameMapManager.loadMapsFromConfig();
        player.sendMessage(Component.text("All map configurations have been reloaded.", NamedTextColor.GREEN));
    }

    // Per-map editing gate on top of heroes.mapadmin: heroes.mapadmin.map.<map>. Ops pass through
    // the registered heroes.mapadmin.map.* parent (op default); restricted mappers get explicit
    // per-map grants (or the wildcard via LuckPerms) so a mapper can be limited to exactly the
    // maps they're building. Messages and returns true when denied.
    private boolean deniedForMap(Player player, String mapName) {
        if (canEditMap(player, mapName)) return false;
        player.sendMessage(Component.text("You don't have access to edit map: " + mapName, NamedTextColor.RED));
        return true;
    }

    // Also used by tab completion, so restricted mappers only see their own maps.
    private static boolean canEditMap(Player player, String mapName) {
        String node = MapAdmin.mapPermissionNode(mapName);
        // Lazy registration, parented to the op-defaulted wildcard Heroes registers at enable —
        // this is what lets plain ops pass under LuckPerms (LP only honors REGISTERED defaults).
        if (Bukkit.getPluginManager().getPermission(node) == null) {
            Permission child = new Permission(node, PermissionDefault.FALSE);
            child.addParent("heroes.mapadmin.map.*", true);
            Bukkit.getPluginManager().addPermission(child);
        }
        return player.hasPermission(node);
    }

    @Override
    protected List<String> complete(CommandSender sender, String[] args) {
        if (args.length == 1) {
            List<String> subs = new ArrayList<>(
                    Arrays.asList("list", "edit", "save", "get", "set", "reload"));
            if (sender.hasPermission("heroes.mapadmin.create")) subs.add("create");
            return TabComplete.startsWith(subs, args[0]);
        }
        if (args.length == 2 && (args[0].equalsIgnoreCase("edit") || args[0].equalsIgnoreCase("get") || args[0].equalsIgnoreCase("set"))) {
            List<String> maps = GameMapManager.getAllMapNames();
            // Restricted mappers only see the maps they can actually edit.
            if (sender instanceof Player p) {
                maps = maps.stream().filter(name -> canEditMap(p, name)).toList();
            }
            return TabComplete.startsWith(maps, args[1]);
        }
        if (args.length == 3 && (args[0].equalsIgnoreCase("get") || args[0].equalsIgnoreCase("set"))) {
            return TabComplete.startsWith(MapAdmin.EDITABLE_PROPERTIES, args[2]);
        }
        return Collections.emptyList();
    }
}
