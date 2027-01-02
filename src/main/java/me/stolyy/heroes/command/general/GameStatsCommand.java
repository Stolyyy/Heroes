package me.stolyy.heroes.command.general;

import me.stolyy.heroes.command.HeroesCommand;
import me.stolyy.heroes.game.LastGameStats;
import me.stolyy.heroes.game.LastGameStats.Row;
import me.stolyy.heroes.game.LastGameStats.Snapshot;
import me.stolyy.heroes.hero.HeroConfig;
import me.stolyy.heroes.util.GameConfigManager;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.JoinConfiguration;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * /gamestats — every participant of the player's last finished game with hero, kills and deaths; each
 * row's hover has the damage breakdown and a click to that player's /stats. Reads {@link LastGameStats}.
 */
public class GameStatsCommand extends HeroesCommand {
    public static final String NAME = "gamestats";
    private static final int TOP_ABILITIES = 3;

    public GameStatsCommand() {
        super(NAME, "Show the full stats of your last game", "/" + NAME, List.of("lastgame"));
    }

    @Override
    protected void execute(Player player, String[] args) {
        Snapshot snapshot = LastGameStats.lastFor(player.getUniqueId());
        if (snapshot == null) {
            player.sendMessage(GameConfigManager.getMessage("end.breakdown.none", Map.of(
                    "minutes", String.valueOf(TimeUnit.MILLISECONDS.toMinutes(LastGameStats.RETENTION_MS)))));
            return;
        }

        long seconds = snapshot.durationMs() / 1000;
        player.sendMessage(Component.empty());
        player.sendMessage(GameConfigManager.getMessage("end.breakdown.header", Map.of(
                "mode", snapshot.mode(),
                "map", snapshot.map(),
                "duration", String.format("%d:%02d", seconds / 60, seconds % 60))));
        player.sendMessage(snapshot.winner() == null
                ? GameConfigManager.getMessage("end.breakdown.draw")
                : GameConfigManager.getMessage("end.breakdown.winner", Map.of("team", legacy(
                        Component.text(snapshot.winner().displayName(), snapshot.winner().textColor())))));
        for (Row row : snapshot.rows()) {
            player.sendMessage(rowLine(row));
        }
    }

    private static Component rowLine(Row row) {
        Component line = GameConfigManager.getMessage("end.breakdown.row", Map.of(
                "name", legacy(Component.text(row.name(), row.team().textColor())),
                "hero", HeroConfig.formatName(row.hero()),
                "kills", String.valueOf(row.kills()),
                "deaths", String.valueOf(row.deaths())));
        if (row.bot()) line = line.append(GameConfigManager.getMessage("end.breakdown.tag-bot"));
        if (row.leftEarly()) line = line.append(GameConfigManager.getMessage("end.breakdown.tag-left"));

        List<Component> hover = new ArrayList<>();
        hover.add(GameConfigManager.getMessage("end.breakdown.hover-dealt", Map.of("damage", damageText(row.damageDealt()))));
        hover.add(GameConfigManager.getMessage("end.breakdown.hover-void-dealt", Map.of("damage", damageText(row.voidDamageDealt()))));
        hover.add(GameConfigManager.getMessage("end.breakdown.hover-taken", Map.of("damage", damageText(row.damageTaken()))));
        hover.add(GameConfigManager.getMessage("end.breakdown.hover-void-taken", Map.of("damage", damageText(row.voidDamageTaken()))));
        List<Map.Entry<String, Double>> topAbilities = row.damageByAbility().entrySet().stream()
                .sorted(Map.Entry.<String, Double>comparingByValue().reversed())
                .limit(TOP_ABILITIES)
                .toList();
        for (int i = 0; i < topAbilities.size(); i++) {
            Map.Entry<String, Double> ability = topAbilities.get(i);
            hover.add(GameConfigManager.getMessage("end.stats.dealt-ability", Map.of(
                    "rank", String.valueOf(i + 1),
                    "ability", ability.getKey(),
                    "damage", damageText(ability.getValue()),
                    "share", String.valueOf(Math.round(100 * ability.getValue() / row.damageDealt())))));
        }
        if (!row.bot()) hover.add(GameConfigManager.getMessage("end.breakdown.hover-stats-link"));

        line = line.hoverEvent(HoverEvent.showText(Component.join(JoinConfiguration.newlines(), hover)));
        return row.bot() ? line : line.clickEvent(ClickEvent.runCommand("/stats " + row.name()));
    }

    private static String legacy(Component component) {
        return LegacyComponentSerializer.legacyAmpersand().serialize(component);
    }

    private static String damageText(double damage) {
        return String.format("%.1f", damage);
    }
}
