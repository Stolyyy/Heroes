package me.stolyy.heroes.discord;

import me.stolyy.heroes.hero.HeroConfig;
import net.dv8tion.jda.api.components.selections.SelectMenu;
import net.dv8tion.jda.api.events.interaction.command.CommandAutoCompleteInteractionEvent;
import net.dv8tion.jda.api.events.interaction.command.SlashCommandInteractionEvent;
import net.dv8tion.jda.api.events.interaction.component.StringSelectInteractionEvent;
import net.dv8tion.jda.api.interactions.commands.Command;
import net.dv8tion.jda.api.interactions.commands.build.SlashCommandData;

import java.util.List;
import java.util.Locale;

/** One Discord slash command registered on the configured guild, plus any select menus it attaches. */
interface BotCommand {
    char COMPONENT_ID_SEPARATOR = ':';

    String name();

    SlashCommandData definition();

    void handle(SlashCommandInteractionEvent event);

    default void autocomplete(CommandAutoCompleteInteractionEvent event) {}

    /**
     * Handles a pick on a string select menu this command attached, routed by the component id's
     * {@code <name>:} prefix (see {@link #componentId}). {@code data} is the rest of the id.
     */
    default void select(StringSelectInteractionEvent event, String data) {
        throw new UnsupportedOperationException("Discord command /" + name() + " attaches no select menus");
    }

    /** Component id routed back to {@link #select}; Discord caps it at 100 characters. */
    default String componentId(String data) {
        String id = name() + COMPONENT_ID_SEPARATOR + data;
        if (id.length() > SelectMenu.ID_MAX_LENGTH) {
            throw new IllegalArgumentException("Discord component id longer than "
                    + SelectMenu.ID_MAX_LENGTH + " characters: " + id);
        }
        return id;
    }

    /** Replies with up to 25 non-admin-only hero choices matching the user's partial input. */
    static void autocompleteHeroes(CommandAutoCompleteInteractionEvent event) {
        String query = event.getFocusedOption().getValue().toLowerCase(Locale.ROOT);
        List<Command.Choice> choices = HeroConfig.getAvailableNames().stream()
                .filter(id -> !HeroConfig.isAdminOnly(id))
                .sorted()
                .filter(id -> id.contains(query)
                        || HeroConfig.formatName(id).toLowerCase(Locale.ROOT).contains(query))
                .limit(25)
                .map(id -> new Command.Choice(HeroConfig.formatName(id), id))
                .toList();
        event.replyChoices(choices).queue();
    }
}
