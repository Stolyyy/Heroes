package me.stolyy.heroes.command.general;

import me.stolyy.heroes.ability.kit.bug.CharmConfig;
import me.stolyy.heroes.ability.kit.bug.Charms;
import me.stolyy.heroes.command.HeroesCommand;
import me.stolyy.heroes.command.TabComplete;
import me.stolyy.heroes.hero.HeroConfig;
import me.stolyy.heroes.hero.HeroManager;
import me.stolyy.heroes.progression.PlayerStats;
import me.stolyy.heroes.progression.PlayerStatsManager;
import me.stolyy.heroes.progression.StatsFormat;
import me.stolyy.heroes.util.GameConfigManager;
import me.stolyy.heroes.vfx.ui.gui.BugCharmsGUI;
import me.stolyy.heroes.vfx.ui.gui.GUIManager;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Map;
import java.util.Set;

/** {@code /charms} opens Bug's charm menu; {@code /charms <player>} lists what that player has equipped. */
public class CharmsCommand extends HeroesCommand {
    public CharmsCommand() {
        super("charms", "Opens Bug's charm menu, or lists a player's charms",
                "/charms [player]", List.of("charm", "bugcharms", "bugcharm"));
    }

    @Override
    protected void execute(Player player, String[] args) {
        if (args.length > 0) {
            sendCharms(player, args[0]);
            return;
        }
        if (HeroManager.getHeroName(player) == null) {
            player.sendMessage(Component.text("You don't have a hero selected.", NamedTextColor.RED));
            return;
        }

        GUIManager.open(player, new BugCharmsGUI(player));
    }

    private static void sendCharms(Player viewer, String targetName) {
        PlayerStats stats = PlayerStatsManager.lookupByName(targetName);
        if (stats == null) {
            viewer.sendMessage(GameConfigManager.getMessage("charms.not-found", Map.of("player", targetName)));
            return;
        }
        String name = StatsFormat.displayName(stats, targetName);
        Set<Charms> charms = HeroManager.savedCharms(stats);
        if (charms.isEmpty()) {
            viewer.sendMessage(GameConfigManager.getMessage("charms.list-none", Map.of("player", name)));
            return;
        }

        int used = charms.stream().mapToInt(CharmConfig::getCost).sum();
        viewer.sendMessage(GameConfigManager.getMessage("charms.list-header", Map.of(
                "player", name,
                "used", String.valueOf(used),
                "total", String.valueOf(CharmConfig.notches()))));
        for (Charms charm : charms) {
            viewer.sendMessage(GameConfigManager.getMessage("charms.list-line", Map.of(
                            "charm", HeroConfig.formatName(charm.name()),
                            "cost", String.valueOf(CharmConfig.getCost(charm))))
                    .hoverEvent(HoverEvent.showText(
                            Component.text(CharmConfig.getDescription(charm), NamedTextColor.GRAY))));
        }
    }

    @Override
    protected List<String> complete(CommandSender sender, String[] args) {
        return args.length == 1 ? TabComplete.onlinePlayers(args[0]) : List.of();
    }
}
