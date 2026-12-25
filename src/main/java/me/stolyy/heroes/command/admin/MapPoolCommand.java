package me.stolyy.heroes.command.admin;

import me.stolyy.heroes.command.HeroesCommand;
import me.stolyy.heroes.command.TabComplete;
import me.stolyy.heroes.game.GameMode;
import me.stolyy.heroes.game.map.GameMap;
import me.stolyy.heroes.game.map.GameMapManager;
import me.stolyy.heroes.game.map.MapAdmin;
import me.stolyy.heroes.vfx.ui.ChatPanel;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.command.CommandSender;

import java.util.ArrayList;
import java.util.Map;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Per-mode map pool management: {@code /mappool <1v1|2v2|custom[,...]> <add|remove|list> [map|*]} ({@code *} is every map),
 * plus {@code /mappool list} (every map with its modes) and {@code /mappool diff <modeA> <modeB>}.
 */
public class MapPoolCommand extends HeroesCommand {
    private static final String ALL_MAPS = "*";

    public MapPoolCommand() {
        super("mappool", "Manage which maps are in each game mode's pool",
                "/mappool <list | diff <modeA> <modeB> | <mode[,mode...]> <add|remove|list> [map|*]>",
                List.of("mp", "map_pool"), "heroes.mappool", false);
    }

    @Override
    protected void execute(CommandSender sender, String[] args) {
        if (args.length == 1 && args[0].equalsIgnoreCase("list")) {
            listAll(sender);
            return;
        }
        if (args.length > 0 && args[0].equalsIgnoreCase("diff")) {
            diff(sender, args);
            return;
        }
        if (args.length < 2) {
            sendUsage(sender);
            return;
        }

        List<GameMode> modes = parseModes(sender, args[0]);
        if (modes == null) return;

        String action = args[1].toLowerCase(Locale.ROOT);
        if (action.equals("list")) {
            for (GameMode mode : modes) {
                List<String> names = GameMapManager.getMapsForMode(mode).stream().map(GameMap::name).sorted().toList();
                sender.sendMessage(ChatPanel.header(mode.displayName() + " pool (" + names.size() + ")"));
                sender.sendMessage(ChatPanel.row("Maps", names.stream()
                        .map(name -> poolLink(Component.text(name, NamedTextColor.WHITE), mode, name, true)).toList()));
            }
            return;
        }

        if (!action.equals("add") && !action.equals("remove")) {
            sender.sendMessage(Component.text("Unknown action: " + args[1] + " (add, remove, list)", NamedTextColor.RED));
            return;
        }
        if (args.length < 3) {
            sender.sendMessage(ChatPanel.usage("/mappool " + args[0] + " " + action + " <map>"));
            return;
        }

        String mapName = String.join(" ", Arrays.copyOfRange(args, 2, args.length));
        boolean add = action.equals("add");
        if (mapName.equals(ALL_MAPS)) {
            changeAll(sender, modes, add);
            return;
        }
        if (MapAdmin.mapConfigFile(mapName) == null) {
            sender.sendMessage(Component.text("Map not found: " + mapName, NamedTextColor.RED));
            return;
        }

        for (MapAdmin.PoolChange result : MapAdmin.setPoolMembership(mapName, modes, add)) {
            if (result.changed()) {
                sender.sendMessage(Component.text((add ? "Added " : "Removed ") + mapName
                        + (add ? " to " : " from ") + result.mode().displayName() + " pool.", NamedTextColor.GREEN));
            } else {
                sender.sendMessage(Component.text(result.mode().displayName() + ": " + result.error(), NamedTextColor.RED));
            }
        }
    }

    /** Applies the change to every map; maps already in the wanted state are skipped quietly. */
    private void changeAll(CommandSender sender, List<GameMode> modes, boolean add) {
        Map<GameMode, Integer> changed = new EnumMap<>(GameMode.class);
        for (String name : GameMapManager.getAllMapNames()) {
            for (MapAdmin.PoolChange result : MapAdmin.setPoolMembership(name, modes, add)) {
                if (result.changed()) changed.merge(result.mode(), 1, Integer::sum);
            }
        }
        for (GameMode mode : modes) {
            sender.sendMessage(Component.text((add ? "Added " : "Removed ") + changed.getOrDefault(mode, 0) + " map(s) "
                    + (add ? "to " : "from ") + mode.displayName() + " pool, which now holds "
                    + GameMapManager.getMapsForMode(mode).size() + ".", NamedTextColor.GREEN));
        }
    }

    private void listAll(CommandSender sender) {
        List<String> names = GameMapManager.getAllMapNames();
        sender.sendMessage(ChatPanel.header("Map pools (" + names.size() + ")"));
        Map<List<GameMode>, List<String>> mapsByModes = new LinkedHashMap<>();
        for (String name : names) {
            List<GameMode> modes = Stream.of(GameMode.values())
                    .filter(GameMapManager.findMapByName(name).supportedModes()::contains).toList();
            mapsByModes.computeIfAbsent(modes, key -> new ArrayList<>()).add(name);
        }
        mapsByModes.entrySet().stream()
                .sorted(Comparator.comparingInt(group -> -group.getKey().size()))
                .forEach(group -> sender.sendMessage(ChatPanel.row(
                        group.getKey().isEmpty() ? "No pool" : group.getKey().stream()
                                .map(GameMode::displayName).collect(Collectors.joining(" + ")),
                        group.getValue().stream().map(name -> mapWithModes(name, group.getKey())).toList())));
        sender.sendMessage(ChatPanel.buttons(Stream.of(GameMode.values())
                .map(mode -> ChatPanel.button(mode.displayName(), "/mappool " + mode.token() + " list")).toList()));
    }

    /** A map's name; hover lists which modes have it. */
    private static Component mapWithModes(String name, List<GameMode> modes) {
        Component[] lines = Stream.of(GameMode.values())
                .map(mode -> Component.text((modes.contains(mode) ? "✔ " : "✘ ") + mode.displayName(),
                        modes.contains(mode) ? NamedTextColor.GREEN : NamedTextColor.DARK_GRAY))
                .toArray(Component[]::new);
        return ChatPanel.hover(Component.text(name, modes.isEmpty() ? NamedTextColor.GRAY : NamedTextColor.WHITE), lines);
    }

    /** A map's name that puts the command adding it to or removing it from {@code mode}'s pool in the chat box. */
    private static Component poolLink(Component text, GameMode mode, String name, boolean inPool) {
        return ChatPanel.suggestion(text, "/mappool " + mode.token() + (inPool ? " remove " : " add ") + name);
    }

    private void diff(CommandSender sender, String[] args) {
        if (args.length < 3) {
            sender.sendMessage(ChatPanel.usage("/mappool diff <modeA> <modeB>"));
            return;
        }
        Optional<GameMode> a = GameMode.fromToken(args[1]);
        Optional<GameMode> b = GameMode.fromToken(args[2]);
        if (a.isEmpty() || b.isEmpty()) {
            sender.sendMessage(Component.text("Unknown mode: " + (a.isEmpty() ? args[1] : args[2])
                    + " (1v1, 2v2, custom)", NamedTextColor.RED));
            return;
        }
        List<String> poolA = GameMapManager.getMapsForMode(a.get()).stream().map(GameMap::name).sorted().toList();
        List<String> poolB = GameMapManager.getMapsForMode(b.get()).stream().map(GameMap::name).sorted().toList();
        sender.sendMessage(ChatPanel.header(a.get().displayName() + " and " + b.get().displayName() + " pools"));
        sender.sendMessage(onlyIn(a.get(), b.get(), poolA, poolB));
        sender.sendMessage(onlyIn(b.get(), a.get(), poolB, poolA));
    }

    /** The maps in {@code mode}'s pool but not in {@code other}'s; a click offers to add one to {@code other}. */
    private static Component onlyIn(GameMode mode, GameMode other, List<String> pool, List<String> otherPool) {
        List<Component> maps = pool.stream().filter(name -> !otherPool.contains(name))
                .map(name -> poolLink(Component.text(name, NamedTextColor.WHITE), other, name, false)).toList();
        return ChatPanel.row("Only in " + mode.displayName(),
                maps.isEmpty() ? List.of(Component.text("none", NamedTextColor.DARK_GRAY)) : maps);
    }

    private static List<GameMode> parseModes(CommandSender sender, String token) {
        List<GameMode> modes = new ArrayList<>();
        for (String part : token.split(",")) {
            Optional<GameMode> parsed = GameMode.fromToken(part);
            if (parsed.isEmpty()) {
                sender.sendMessage(Component.text("Unknown mode: " + part + " (1v1, 2v2, custom)", NamedTextColor.RED));
                return null;
            }
            if (!modes.contains(parsed.get())) modes.add(parsed.get());
        }
        return modes;
    }

    private static boolean inPool(GameMode mode, String mapName) {
        return GameMapManager.getMapsForMode(mode).stream().anyMatch(m -> m.name().equals(mapName));
    }

    @Override
    protected List<String> complete(CommandSender sender, String[] args) {
        if (args.length == 1) {
            // A comma list completes its last token and keeps the prefix already typed.
            int comma = args[0].lastIndexOf(',');
            if (comma >= 0) {
                String head = args[0].substring(0, comma + 1);
                return TabComplete.startsWith(GameMode.tokens(), args[0].substring(comma + 1))
                        .stream().map(m -> head + m).toList();
            }
            return TabComplete.startsWith(List.of("1v1", "2v2", "custom", "list", "diff"), args[0]);
        }
        if (args[0].equalsIgnoreCase("diff")) {
            return args.length <= 3 ? TabComplete.startsWith(GameMode.tokens(), args[args.length - 1]) : Collections.emptyList();
        }
        if (args.length == 2) {
            return TabComplete.startsWith(List.of("add", "remove", "list"), args[1]);
        }
        if (args.length == 3) {
            List<GameMode> modes = new ArrayList<>();
            for (String part : args[0].split(",")) {
                Optional<GameMode> parsed = GameMode.fromToken(part);
                if (parsed.isEmpty()) return Collections.emptyList();
                modes.add(parsed.get());
            }
            // add offers maps missing from at least one named pool; remove offers maps in at least one.
            boolean add = args[1].equalsIgnoreCase("add");
            List<String> options = GameMapManager.getAllMapNames().stream()
                    .filter(name -> add
                            ? !modes.stream().allMatch(m -> inPool(m, name))
                            : modes.stream().anyMatch(m -> inPool(m, name)))
                    .toList();
            List<String> withAll = new ArrayList<>(options);
            withAll.add(ALL_MAPS);
            return TabComplete.startsWith(withAll, args[2]);
        }
        return Collections.emptyList();
    }
}
