package me.stolyy.heroes.discord;

import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.game.MatchLog;
import me.stolyy.heroes.hero.HeroConfig;
import me.stolyy.heroes.progression.PlayerStats;
import me.stolyy.heroes.progression.PlayerStatsManager;
import me.stolyy.heroes.progression.StatsFormat;
import me.stolyy.heroes.util.DiscordWebhook;
import me.stolyy.heroes.util.GameConfigManager;
import net.dv8tion.jda.api.EmbedBuilder;
import net.dv8tion.jda.api.components.actionrow.ActionRow;
import net.dv8tion.jda.api.components.selections.SelectOption;
import net.dv8tion.jda.api.components.selections.StringSelectMenu;
import net.dv8tion.jda.api.entities.MessageEmbed;
import net.dv8tion.jda.api.events.interaction.command.SlashCommandInteractionEvent;
import net.dv8tion.jda.api.events.interaction.component.StringSelectInteractionEvent;
import net.dv8tion.jda.api.interactions.InteractionHook;
import net.dv8tion.jda.api.interactions.commands.OptionMapping;
import net.dv8tion.jda.api.interactions.commands.OptionType;
import net.dv8tion.jda.api.interactions.commands.build.Commands;
import net.dv8tion.jda.api.interactions.commands.build.SlashCommandData;
import org.bukkit.Bukkit;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * {@code /games <player>} — lists the player's last 10 finished matches from monthly JSONL match logs,
 * with a select menu that shows one of them in detail to whoever picks it (ephemeral).
 *
 * <p>The menu carries everything needed to find the game again: its component id holds the
 * player's UUID and each option value the game's {@code endedAt} millis, which also names the
 * monthly log file. Nothing is kept in memory between the list and the pick.
 */
final class GamesSlashCommand implements BotCommand {
    private static final int MAX_GAMES = 10;
    private static final String SEP = " • ";
    private static final DateTimeFormatter OPTION_TIME =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm 'UTC'", Locale.ROOT).withZone(ZoneOffset.UTC);
    // Room kept free in a field for the "… N more" line, and per later field so every side still fits.
    private static final int MORE_LINE_RESERVE = 16;
    private static final int LATER_FIELD_RESERVE = 48;

    @Override
    public String name() {
        return "games";
    }

    @Override
    public SlashCommandData definition() {
        return Commands.slash(name(), "Show a player's last 10 finished games")
                .addOption(OptionType.STRING, "player", "Minecraft username", true);
    }

    @Override
    public void handle(SlashCommandInteractionEvent event) {
        String playerArg = event.getOption("player", "", OptionMapping::getAsString).trim();

        event.deferReply().queue();
        InteractionHook hook = event.getHook();

        // Step 1: resolve username -> UUID on the main thread via PlayerStatsManager.
        Bukkit.getScheduler().runTask(Heroes.getInstance(), () -> {
            PlayerStats stats = PlayerStatsManager.lookupByName(playerArg);
            if (stats == null) {
                DiscordBot.replyText(hook, DiscordBot.unknownPlayerMessage(playerArg));
                return;
            }
            UUID playerId = stats.playerId();
            String displayName = StatsFormat.displayName(stats, playerArg);
            int lookbackMonths = GameConfigManager.getDiscordBotGamesLookbackMonths();

            // Step 2: scan monthly match-log files asynchronously.
            Bukkit.getScheduler().runTaskAsynchronously(Heroes.getInstance(), () -> {
                List<MatchLog.PlayerGameRecord> games = MatchLog.recentGamesForPlayer(playerId, MAX_GAMES, lookbackMonths);
                EmbedBuilder embed = new EmbedBuilder()
                        .setColor(DiscordBot.EMBED_COLOR)
                        .setTitle(DiscordWebhook.escapeMarkdown(displayName) + " — Recent Games");

                if (games.isEmpty()) {
                    embed.setDescription("No finished games found in the last " + lookbackMonths
                            + (lookbackMonths == 1 ? " month." : " months."));
                    DiscordBot.replyEmbed(hook, embed);
                    return;
                }

                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < games.size(); i++) {
                    MatchLog.PlayerGameRecord g = games.get(i);
                    if (i > 0) sb.append('\n');
                    long epochSeconds = g.endedAt() / 1000L;
                    sb.append("**").append(outcomeWord(g.outcome())).append("**")
                            .append(SEP).append(DiscordWebhook.escapeMarkdown(g.mode()))
                            .append(SEP).append(DiscordWebhook.escapeMarkdown(g.map()))
                            .append(SEP).append(DiscordWebhook.escapeMarkdown(heroDisplay(g.hero())))
                            .append(" • `").append(g.kills()).append('/').append(g.deaths()).append("` K/D")
                            .append(" • <t:").append(epochSeconds).append(":R>");
                }
                embed.setDescription(sb.toString());
                DiscordBot.replyEmbed(hook, embed, ActionRow.of(gamePicker(playerId, games)));
            });
        });
    }

    // Option labels and descriptions are plain text in Discord (no markdown, no mentions), so they
    // are not escaped; they are only cut to Discord's length limits.
    private StringSelectMenu gamePicker(UUID playerId, List<MatchLog.PlayerGameRecord> games) {
        StringSelectMenu.Builder menu = StringSelectMenu.create(componentId(playerId.toString()))
                .setPlaceholder("Pick a game to see its details");
        for (MatchLog.PlayerGameRecord g : games) {
            String label = outcomeWord(g.outcome()) + SEP + g.mode() + SEP + g.map() + SEP + heroDisplay(g.hero());
            String description = "K/D " + g.kills() + "/" + g.deaths() + SEP
                    + StatsFormat.round(g.damageDealt()) + " damage" + SEP
                    + OPTION_TIME.format(Instant.ofEpochMilli(g.endedAt()));
            menu.addOptions(SelectOption.of(cut(label, SelectOption.LABEL_MAX_LENGTH), Long.toString(g.endedAt()))
                    .withDescription(cut(description, SelectOption.DESCRIPTION_MAX_LENGTH)));
        }
        return menu.build();
    }

    @Override
    public void select(StringSelectInteractionEvent event, String data) {
        UUID playerId = UUID.fromString(data);
        long endedAt = Long.parseLong(event.getValues().getFirst());

        event.deferReply(true).queue();
        InteractionHook hook = event.getHook();

        Bukkit.getScheduler().runTask(Heroes.getInstance(), () -> {
            int lookbackMonths = GameConfigManager.getDiscordBotGamesLookbackMonths();
            Bukkit.getScheduler().runTaskAsynchronously(Heroes.getInstance(), () -> {
                MatchLog.MatchDetails game = MatchLog.findGame(playerId, endedAt, lookbackMonths);
                if (game == null) {
                    DiscordBot.replyText(hook, "That game is no longer available.");
                    return;
                }
                DiscordBot.replyEmbed(hook, detailEmbed(game, playerId.toString()));
            });
        });
    }

    private static EmbedBuilder detailEmbed(MatchLog.MatchDetails game, String playerUuid) {
        String mode = DiscordWebhook.escapeMarkdown(game.mode());
        String map = DiscordWebhook.escapeMarkdown(game.map());
        long epochSeconds = game.endedAt() / 1000L;

        EmbedBuilder embed = new EmbedBuilder()
                .setColor(DiscordBot.EMBED_COLOR)
                .setTitle(mode + " on " + map)
                .addField("Mode", mode, true)
                .addField("Map", map, true)
                .addField("Duration", duration(game.durationMs()), true)
                .addField("Ended", "<t:" + epochSeconds + ":f>\n<t:" + epochSeconds + ":R>", true)
                .addField("Result", result(game), true);
        if (game.seriesRound() != null) {
            embed.addField("Series", "Round " + game.seriesRound(), true);
        }

        Map<String, List<MatchLog.ParticipantRecord>> sides = new LinkedHashMap<>();
        if (game.winner() != null) sides.put(game.winner(), new ArrayList<>());
        for (MatchLog.ParticipantRecord p : game.participants()) {
            sides.computeIfAbsent(p.team(), team -> new ArrayList<>()).add(p);
        }
        // A winner with no recorded participant (every member was a spectator by the end) has no lines.
        sides.values().removeIf(List::isEmpty);

        int sidesLeft = sides.size();
        for (Map.Entry<String, List<MatchLog.ParticipantRecord>> side : sides.entrySet()) {
            sidesLeft--;
            List<MatchLog.ParticipantRecord> members = side.getValue();
            String fieldName = DiscordWebhook.escapeMarkdown(words(side.getKey()))
                    + " — " + outcomeWord(members.getFirst().outcome());
            int budget = Math.min(MessageEmbed.VALUE_MAX_LENGTH, MessageEmbed.EMBED_MAX_LENGTH_BOT
                    - embed.length() - fieldName.length() - sidesLeft * LATER_FIELD_RESERVE);
            List<String> lines = members.stream().map(p -> participantLine(p, playerUuid)).toList();
            embed.addField(fieldName, fitLines(lines, budget), false);
        }
        return embed;
    }

    private static String participantLine(MatchLog.ParticipantRecord p, String playerUuid) {
        String name = DiscordWebhook.escapeMarkdown(p.name() == null ? "unknown" : p.name());
        boolean picked = !p.bot() && playerUuid.equals(p.uuid());
        StringBuilder line = new StringBuilder();
        if (picked) line.append("▶ **").append(name).append("**");
        else line.append(name);
        line.append(SEP).append(DiscordWebhook.escapeMarkdown(heroDisplay(p.hero() == null ? "unknown" : p.hero())))
                .append(" • `").append(p.kills()).append('/').append(p.deaths()).append("` K/D")
                .append(SEP).append(StatsFormat.round(p.damageDealt())).append(" dmg");
        if (p.bot()) line.append(SEP).append("bot");
        if (p.leftEarly()) line.append(SEP).append("left early");
        return line.toString();
    }

    /** Joins lines up to {@code maxLength}, ending with "… N more" when the rest does not fit. */
    private static String fitLines(List<String> lines, int maxLength) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < lines.size(); i++) {
            String next = (out.isEmpty() ? "" : "\n") + lines.get(i);
            boolean last = i == lines.size() - 1;
            int limit = last ? maxLength : maxLength - MORE_LINE_RESERVE;
            if (out.length() + next.length() > limit) {
                if (!out.isEmpty()) out.append('\n');
                return out.append("… ").append(lines.size() - i).append(" more").toString();
            }
            out.append(next);
        }
        return out.toString();
    }

    private static String result(MatchLog.MatchDetails game) {
        String outcome = game.winner() == null ? "Draw" : words(game.winner()) + " won";
        return game.endReason() == null
                ? DiscordWebhook.escapeMarkdown(outcome)
                : DiscordWebhook.escapeMarkdown(outcome + " (" + words(game.endReason()) + ")");
    }

    private static String duration(long durationMs) {
        if (durationMs <= 0) return "unknown";
        long seconds = durationMs / 1000L;
        return String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60);
    }

    private static String outcomeWord(MatchLog.MatchOutcome outcome) {
        return switch (outcome) {
            case WIN -> "Win";
            case LOSS -> "Loss";
            case DRAW -> "Draw";
        };
    }

    private static String heroDisplay(String hero) {
        return HeroConfig.exists(hero) ? HeroConfig.formatName(hero) : hero;
    }

    // Team and end-reason names are stored as enum constants ("RED", "LAST_TEAM_STANDING"). They are
    // formatted from the raw text rather than looked up, so a renamed constant cannot break old lines.
    private static String words(String constant) {
        String spaced = constant.toLowerCase(Locale.ROOT).replace('_', ' ');
        return Character.toUpperCase(spaced.charAt(0)) + spaced.substring(1);
    }

    private static String cut(String text, int maxLength) {
        return text.length() <= maxLength ? text : text.substring(0, maxLength - 1) + "…";
    }
}
