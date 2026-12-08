package me.stolyy.heroes.command.general;

import me.stolyy.heroes.command.HeroesCommand;
import me.stolyy.heroes.command.TabComplete;
import me.stolyy.heroes.util.GuideConfig;
import me.stolyy.heroes.util.GuideConfig.Action;
import me.stolyy.heroes.util.GuideConfig.Topic;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Map;

/** /guide — clickable help pages from {@code guide.yml}: a topic list, then one page per topic. */
public class GuideCommand extends HeroesCommand {
    private static final MiniMessage MM = MiniMessage.miniMessage();

    public GuideCommand() {
        super("guide", "Show the Heroes guide", "/guide [topic]", List.of("tutorial"));
    }

    @Override
    protected void execute(Player player, String[] args) {
        if (args.length == 0) {
            sendHome(player);
            return;
        }
        Topic topic = GuideConfig.topic(args[0]);
        if (topic == null || !canSee(player, topic)) {
            player.sendMessage(format("unknown-topic", Map.of("topic", MM.escapeTags(args[0]))));
            return;
        }
        sendTopic(player, topic);
    }

    private static void sendHome(Player player) {
        player.sendMessage(MM.deserialize(GuideConfig.title()));
        player.sendMessage(MM.deserialize(GuideConfig.homeIntro()));
        for (Topic topic : GuideConfig.homeTopics()) {
            if (!canSee(player, topic)) continue;
            player.sendMessage(topicLink(topic, "topic-entry"));
        }
    }

    private static void sendTopic(Player player, Topic topic) {
        player.sendMessage(format("page-header", Map.of("name", topic.name())));
        for (String line : topic.lines()) {
            player.sendMessage(MM.deserialize(line));
        }

        if (!topic.actions().isEmpty()) {
            Component buttons = Component.empty();
            for (int i = 0; i < topic.actions().size(); i++) {
                if (i > 0) buttons = buttons.append(Component.space());
                buttons = buttons.append(actionButton(topic.actions().get(i)));
            }
            player.sendMessage(buttons);
        }

        List<Topic> related = topic.seeAlso().stream()
                .map(GuideConfig::topic)
                .filter(t -> canSee(player, t))
                .toList();
        if (!related.isEmpty()) {
            Component line = format("see-also", Map.of());
            for (int i = 0; i < related.size(); i++) {
                if (i > 0) line = line.append(format("separator", Map.of()));
                line = line.append(topicLink(related.get(i), "see-also-entry"));
            }
            player.sendMessage(line);
        }

        player.sendMessage(format("back", Map.of())
                .hoverEvent(HoverEvent.showText(format("back-hover", Map.of())))
                .clickEvent(ClickEvent.runCommand("/guide")));
    }

    private static Component topicLink(Topic topic, String formatKey) {
        Map<String, String> vars = Map.of("name", topic.name(), "summary", topic.summary());
        return format(formatKey, vars)
                .hoverEvent(HoverEvent.showText(format("topic-hover", vars)))
                .clickEvent(ClickEvent.runCommand("/guide " + topic.id()));
    }

    private static Component actionButton(Action action) {
        Map<String, String> vars = Map.of("label", action.label(), "command", MM.escapeTags(action.command()));
        Component button = format(action.run() ? "action-run" : "action-suggest", vars)
                .hoverEvent(HoverEvent.showText(format(action.run() ? "action-run-hover" : "action-suggest-hover", vars)));
        return button.clickEvent(action.run()
                ? ClickEvent.runCommand(action.command())
                : ClickEvent.suggestCommand(action.command()));
    }

    private static boolean canSee(Player player, Topic topic) {
        return topic.permission() == null || player.hasPermission(topic.permission());
    }

    // Topic names, summaries and labels are authored MiniMessage, so they go in unescaped.
    private static Component format(String key, Map<String, String> vars) {
        String text = GuideConfig.format(key);
        for (Map.Entry<String, String> entry : vars.entrySet()) {
            text = text.replace("{" + entry.getKey() + "}", entry.getValue());
        }
        return MM.deserialize(text);
    }

    @Override
    protected List<String> complete(CommandSender sender, String[] args) {
        if (args.length != 1) return List.of();
        return TabComplete.startsWith(GuideConfig.allTopics().stream()
                .filter(topic -> topic.permission() == null || sender.hasPermission(topic.permission()))
                .map(Topic::id), args[0]);
    }
}
