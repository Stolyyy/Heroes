package me.stolyy.heroes.command.general;

import me.stolyy.heroes.command.HeroesCommand;
import me.stolyy.heroes.vfx.killeffect.KillEffects;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Location;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * /killeffect - pick the effect that plays on people you kill.
 * <ul>
 *   <li>/killeffect - shows yours and the list</li>
 *   <li>/killeffect &lt;effect&gt; - picks one; /killeffect none - turns it off</li>
 *   <li>/killeffect preview [effect] - plays it on a copy of you in front of you (add "air" to drop it from the sky)</li>
 * </ul>
 */
public class KillEffectCommand extends HeroesCommand {
    public KillEffectCommand() {
        super("killeffect", "Pick the effect that plays on people you kill",
                "/killeffect [effect|none|preview [effect] [air]]", List.of("killeffects", "ke"));
    }

    @Override
    protected void execute(Player player, String[] args) {
        String current = KillEffects.selectedId(player.getUniqueId());
        if (args.length == 0) { // the menu
            me.stolyy.heroes.vfx.ui.gui.GUIManager.open(player, new me.stolyy.heroes.vfx.ui.gui.KillEffectGUI(player));
            return;
        }
        String arg = args[0].toLowerCase(Locale.ROOT);
        if (arg.equals("preview")) {
            String id = args.length >= 2 && !args[1].equalsIgnoreCase("air") ? args[1] : current;
            KillEffects.KillEffect effect = KillEffects.get(id != null ? id : "shatteredice");
            if (effect == null) {
                player.sendMessage(Component.text("No kill effect called '" + id + "'.", NamedTextColor.RED));
                return;
            }
            boolean air = args[args.length - 1].equalsIgnoreCase("air");
            String hero = KillEffects.previewInFront(player, effect, air);
            player.sendActionBar(Component.text(effect.displayName() + " on " + hero, NamedTextColor.GRAY));
            return;
        }
        if (arg.equals("none") || arg.equals("off")) {
            KillEffects.select(player.getUniqueId(), null);
            player.sendMessage(Component.text("Kill effect turned off.", NamedTextColor.GRAY));
            return;
        }
        KillEffects.KillEffect effect = KillEffects.get(arg);
        if (effect == null) {
            player.sendMessage(Component.text("No kill effect called '" + arg + "'. Options: "
                    + String.join(", ", KillEffects.ids()) + ", none", NamedTextColor.RED));
            return;
        }
        if (!KillEffects.isUnlocked(player, effect)) {
            player.sendMessage(Component.text(effect.displayName() + " unlocks at "
                    + KillEffects.requirement(effect) + ".", NamedTextColor.RED));
            return;
        }
        KillEffects.select(player.getUniqueId(), effect.id());
        player.sendMessage(Component.text("Kill effect set to ", NamedTextColor.GRAY)
                .append(Component.text(effect.displayName(), NamedTextColor.AQUA)));
    }

    @Override
    protected List<String> complete(CommandSender sender, String[] args) {
        List<String> out = new ArrayList<>();
        if (args.length == 1) {
            out.addAll(KillEffects.ids());
            out.add("none");
            out.add("preview");
        } else if (args.length == 2 && args[0].equalsIgnoreCase("preview")) {
            out.addAll(KillEffects.ids());
            out.add("air");
        } else if (args.length == 3 && args[0].equalsIgnoreCase("preview")) {
            out.add("air");
        }
        String last = args[args.length - 1].toLowerCase(Locale.ROOT);
        out.removeIf(s -> !s.startsWith(last));
        return out;
    }
}
