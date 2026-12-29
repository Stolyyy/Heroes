package me.stolyy.heroes.command.admin;

import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.CustomModelData;
import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.command.HeroesCommand;
import me.stolyy.heroes.hero.HeroConfig;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.ui.ChatPanel;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;
import java.util.function.Consumer;

/**
 * {@code /editskin <hero> <skin> ...}: changes any skin live (ones made with {@code /addskin} and the built-in ones),
 * writing to the server's {@code heroes/<hero>.yml}. Hold the item you want and:
 * <ul>
 *   <li>{@code head|chest|legs|boots|weapon} - that piece becomes the held item ({@code reset <piece>} undoes it)</li>
 *   <li>{@code model <texture>} - every model the hero builds as {@code <texture>} for this skin (projectiles, ability
 *       models, kill effect props) shows the held item's model instead ({@code model <texture> reset})</li>
 *   <li>{@code set <path> <value>} / {@code unset <path>} - any skin setting, e.g.
 *       {@code set ability_visuals.primary.visuals.trail_visual.particle FLAME}</li>
 *   <li>{@code show} - what the skin sets</li>
 * </ul>
 * Every write keeps a copy of the old file in {@code backups/editskin/}. Changes reach players the next time their hero is
 * built (next game or hero pick).
 */
public class EditSkinCommand extends HeroesCommand {
    private static final List<String> PIECES = List.of("head", "chest", "legs", "boots", "weapon");
    private static final List<String> SLOTS = List.of("primary", "secondary", "smash", "passive", "passive_sneak",
            "passive_drop", "passive_swap");

    public EditSkinCommand() {
        super("editskin", "Change a skin's items, models, particles and sounds",
                "/editskin <hero> <skin> <head|chest|legs|boots|weapon|reset <piece>|model <texture> [reset]|set <path> <value>|unset <path>|show>",
                List.of(), "heroes.editskin", true);
    }

    @Override
    protected void execute(Player player, String[] args) {
        if (args.length < 3) {
            sendUsage(player);
            return;
        }
        String hero = HeroConfig.resolve(args[0]);
        if (!HeroConfig.exists(hero) || hero.equals("default")) {
            fail(player, "No hero called '" + args[0] + "'.");
            return;
        }
        YamlConfiguration live = HeroConfig.getConfig(hero);
        String id = args[1].toLowerCase(Locale.ROOT);
        if (!live.isConfigurationSection("skins." + id)) {
            fail(player, HeroConfig.formatName(hero) + " has no skin '" + id + "'.");
            return;
        }
        String op = args[2].toLowerCase(Locale.ROOT);
        switch (op) {
            case "show" -> show(player, live.getConfigurationSection("skins." + id), hero, id);
            case "head", "chest", "legs", "boots", "weapon" -> {
                ItemStack held = held(player);
                if (held == null) return;
                ConfigurationSection defaults = live.getConfigurationSection("skins.default");
                edit(player, hero, id, s -> {
                    if (op.equals("weapon") && !s.isConfigurationSection("hand") && defaults != null
                            && defaults.isConfigurationSection("hand")) copy(defaults, "hand", s, "hand");
                    s.set(piecePath(op) + ".item", held);
                }, "Set " + op + " to the held item");
            }
            case "reset" -> {
                if (args.length < 4 || !PIECES.contains(args[3].toLowerCase(Locale.ROOT))) {
                    player.sendMessage(ChatPanel.usage("/editskin " + HeroConfig.commandName(hero) + " " + id + " reset <head|chest|legs|boots|weapon>"));
                    return;
                }
                String path = piecePath(args[3].toLowerCase(Locale.ROOT));
                edit(player, hero, id, s -> {
                    s.set(path + ".item", null);
                    if (s.isConfigurationSection(path) && s.getConfigurationSection(path).getKeys(false).isEmpty())
                        s.set(path, null);
                }, "Removed the saved " + args[3].toLowerCase(Locale.ROOT) + " item");
            }
            case "model" -> {
                if (args.length < 4) {
                    player.sendMessage(ChatPanel.usage("/editskin " + HeroConfig.commandName(hero) + " " + id + " model <texture> [reset]"));
                    return;
                }
                String tex = args[3].toLowerCase(Locale.ROOT);
                if (args.length >= 5 && args[4].equalsIgnoreCase("reset")) {
                    edit(player, hero, id, s -> {
                        s.set("models." + tex, null);
                        if (s.isConfigurationSection("models") && s.getConfigurationSection("models").getKeys(false).isEmpty())
                            s.set("models", null);
                    }, "'" + tex + "' uses the pack's own model again");
                    return;
                }
                ItemStack held = held(player);
                if (held == null) return;
                CustomModelData cmd = held.getData(DataComponentTypes.CUSTOM_MODEL_DATA);
                String key = cmd != null && !cmd.strings().isEmpty() ? cmd.strings().get(0) : null;
                Key model = held.getData(DataComponentTypes.ITEM_MODEL);
                String itemModel = model != null ? model.asString() : held.getType().getKey().asString();
                edit(player, hero, id, s -> {
                    s.set("models." + tex + ".key", key);
                    s.set("models." + tex + ".item_model", itemModel);
                }, "'" + tex + "' now shows " + itemModel + (key != null ? " [" + key + "]" : ""));
            }
            case "set" -> {
                if (args.length < 5) {
                    player.sendMessage(ChatPanel.usage("/editskin " + HeroConfig.commandName(hero) + " " + id + " set <path> <value>"));
                    return;
                }
                String path = args[3];
                if (!okPath(player, path)) return;
                Object value = parse(String.join(" ", Arrays.copyOfRange(args, 4, args.length)));
                edit(player, hero, id, s -> s.set(path, value), "Set " + path + " = " + value);
            }
            case "unset" -> {
                if (args.length < 4) {
                    player.sendMessage(ChatPanel.usage("/editskin " + HeroConfig.commandName(hero) + " " + id + " unset <path>"));
                    return;
                }
                String path = args[3];
                if (!okPath(player, path)) return;
                edit(player, hero, id, s -> s.set(path, null), "Removed " + path);
            }
            default -> sendUsage(player);
        }
    }

    private static String piecePath(String piece) {
        return switch (piece) {
            case "head" -> "head";
            case "weapon" -> "hand";
            default -> "armor." + piece;
        };
    }

    private static boolean okPath(Player player, String path) {
        if (!path.matches("[A-Za-z0-9_.-]+") || path.startsWith(".") || path.endsWith(".") || path.contains("..")) {
            fail(player, "Bad path '" + path + "' (letters, numbers, _ and dots only).");
            return false;
        }
        return true;
    }

    /** Numbers, true/false, or text. */
    private static Object parse(String raw) {
        String v = raw.trim();
        if (v.length() >= 2 && (v.startsWith("\"") && v.endsWith("\"") || v.startsWith("'") && v.endsWith("'")))
            return v.substring(1, v.length() - 1);
        if (v.equalsIgnoreCase("true") || v.equalsIgnoreCase("false")) return Boolean.parseBoolean(v);
        if (v.matches("-?\\d{1,9}")) return Integer.parseInt(v);
        if (v.matches("-?\\d*\\.\\d+")) return Double.parseDouble(v);
        return v;
    }

    private static ItemStack held(Player player) {
        ItemStack item = player.getInventory().getItemInMainHand();
        if (item.getType().isAir()) {
            fail(player, "Hold the item you want to use.");
            return null;
        }
        ItemStack c = item.clone();
        c.setAmount(1);
        return c;
    }

    /**
     * Rewrites one skin's block in the server's hero file: the block is read on its own, changed, and put back, so the
     * rest of the file (and its comments) stays as it is. A skin that isn't in the file yet (one that only comes from
     * default.yml) gets a new block at the end of {@code skins:}.
     */
    private static void edit(Player player, String hero, String id, Consumer<ConfigurationSection> change, String done) {
        File file = HeroConfig.getFile(hero);
        YamlConfiguration live = HeroConfig.getConfig(hero);
        try {
            List<String> lines = new ArrayList<>(Files.readAllLines(file.toPath(), StandardCharsets.UTF_8));
            int skins = -1;
            for (int i = 0; i < lines.size(); i++) if (lines.get(i).matches("skins:\\s*(#.*)?")) { skins = i; break; }
            if (skins < 0) {
                lines.add("");
                lines.add("skins:");
                skins = lines.size() - 1;
            }
            int sectionEnd = skins + 1;
            while (sectionEnd < lines.size() && (lines.get(sectionEnd).isEmpty()
                    || Character.isWhitespace(lines.get(sectionEnd).charAt(0)))) sectionEnd++;
            int at = -1;
            for (int i = skins + 1; i < sectionEnd; i++)
                if (lines.get(i).matches("  " + java.util.regex.Pattern.quote(id) + ":\\s*(#.*)?")) { at = i; break; }
            int end;
            List<String> old = new ArrayList<>();
            if (at >= 0) {
                end = at + 1;
                while (end < sectionEnd && (lines.get(end).isBlank() || lines.get(end).startsWith("   "))) end++;
                while (end > at + 1 && lines.get(end - 1).isBlank()) end--;
                for (String l : lines.subList(at, end)) old.add(l.length() >= 2 ? l.substring(2) : l.trim());
            } else {
                at = sectionEnd;
                while (at > skins + 1 && lines.get(at - 1).isBlank()) at--;
                end = at;
            }
            YamlConfiguration block = new YamlConfiguration();
            block.loadFromString(String.join("\n", old));
            ConfigurationSection s = block.isConfigurationSection(id) ? block.getConfigurationSection(id) : block.createSection(id);
            change.accept(s);
            if (s.getKeys(false).isEmpty()) s.set("name", live.getString("skins." + id + ".name", id));
            List<String> fresh = new ArrayList<>();
            for (String l : block.saveToString().split("\\r?\\n")) if (!l.isEmpty()) fresh.add("  " + l);
            lines.subList(at, end).clear();
            lines.addAll(at, fresh);

            String text = String.join("\n", lines) + "\n";
            YamlConfiguration check = new YamlConfiguration();
            check.loadFromString(text); // never write a file that won't parse
            if (live.getDefaults() != null) check.setDefaults(live.getDefaults());
            ConfigurationSection result = check.getConfigurationSection("skins." + id);
            if (result == null) throw new IOException("the skin went missing from skins:");
            new HeroSkin(id, result); // the same checks the plugin runs on load
            backup(file, hero);
            Files.writeString(file.toPath(), text, StandardCharsets.UTF_8);
        } catch (Exception e) {
            fail(player, "Couldn't change it: " + e.getMessage());
            return;
        }
        HeroConfig.reload(hero);
        player.sendMessage(Component.text(done + " on " + HeroConfig.formatName(hero) + " / " + id + ".", NamedTextColor.GREEN));
        player.sendMessage(Component.text("Players see it from their next game. Check: /skin " + HeroConfig.commandName(hero) + " " + id
                + " (an unowned skin is worn until logout; /skin preview clear to stop)",
                NamedTextColor.GRAY));
    }

    private static void show(Player player, ConfigurationSection s, String hero, String id) {
        player.sendMessage(Component.text(HeroConfig.formatName(hero) + " / " + id + ":", NamedTextColor.GOLD));
        int shown = 0;
        for (String k : s.getKeys(true)) {
            if (s.isConfigurationSection(k)) continue;
            Object v = s.get(k);
            String text = v instanceof ItemStack i ? "[item " + i.getType().getKey().getKey() + "]" : String.valueOf(v);
            if (text.length() > 60) text = text.substring(0, 57) + "...";
            player.sendMessage(Component.text("  " + k + ": ", NamedTextColor.GRAY)
                    .append(Component.text(text, NamedTextColor.WHITE)));
            if (++shown >= 40) {
                player.sendMessage(Component.text("  ... (more in heroes/" + hero + ".yml)", NamedTextColor.GRAY));
                break;
            }
        }
    }

    /** Copies {@code from.key} (a value or a whole section) to {@code to.path}. */
    private static void copy(ConfigurationSection from, String key, ConfigurationSection to, String path) {
        if (from.isConfigurationSection(key)) {
            ConfigurationSection src = from.getConfigurationSection(key);
            for (String k : src.getKeys(false)) copy(src, k, to, path + "." + k);
        } else {
            to.set(path, from.get(key));
        }
    }

    private static void backup(File file, String hero) throws IOException {
        File dir = new File(Heroes.getInstance().getDataFolder(), "backups/editskin");
        dir.mkdirs();
        String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss-SSS").format(new Date());
        Files.copy(file.toPath(), new File(dir, hero + "-" + stamp + ".yml").toPath());
    }

    private static void fail(Player player, String msg) {
        player.sendMessage(Component.text(msg, NamedTextColor.RED));
    }

    // ---- tab completion ----

    private static YamlConfiguration textures;

    /** Model textures each hero uses, from the pack (skin-model-textures.yml, generated from Hero4Pack). */
    private static List<String> texturesOf(String hero) {
        if (textures == null) {
            textures = new YamlConfiguration();
            var in = Heroes.getInstance().getResource("skin-model-textures.yml");
            if (in != null) textures = YamlConfiguration.loadConfiguration(new InputStreamReader(in, StandardCharsets.UTF_8));
        }
        return textures.getStringList(hero);
    }

    /** Skin paths worth suggesting: the hero's ability visuals (particles, sounds, models, colours) and the basics. */
    private static List<String> paths(YamlConfiguration live, String hero, String id) {
        TreeSet<String> out = new TreeSet<>(List.of("name", "rarity", "lore", "model_skin"));
        ConfigurationSection skin = live.getConfigurationSection("skins." + id);
        if (skin != null) for (String k : skin.getKeys(true)) if (!skin.isConfigurationSection(k)) out.add(k);
        ConfigurationSection abilities = live.getConfigurationSection("abilities");
        if (abilities != null) {
            for (String slot : List.of("primary", "secondary", "smash")) {
                ConfigurationSection a = abilities.getConfigurationSection(slot);
                if (a != null) for (String k : a.getKeys(true))
                    if (!a.isConfigurationSection(k) && visual(k)) out.add("ability_visuals." + slot + "." + k);
            }
            for (Map<?, ?> p : abilities.getMapList("passives")) {
                Object act = p.get("activation");
                String slot = act == null || act.toString().equalsIgnoreCase("tick") ? "passive"
                        : "passive_" + act.toString().toLowerCase(Locale.ROOT);
                walk(p, "ability_visuals." + slot, out);
            }
        }
        return new ArrayList<>(out);
    }

    private static void walk(Map<?, ?> map, String prefix, TreeSet<String> out) {
        for (Map.Entry<?, ?> e : map.entrySet()) {
            String path = prefix + "." + e.getKey();
            if (e.getValue() instanceof Map<?, ?> m) walk(m, path, out);
            else if (visual(path)) out.add(path);
        }
    }

    private static boolean visual(String path) {
        String p = path.toLowerCase(Locale.ROOT);
        return p.contains("visual") || p.contains("particle") || p.contains("sound") || p.contains("model")
                || p.contains("color") || p.contains("colour") || p.contains("skin") || p.contains("item")
                || p.contains("trail") || p.contains("display");
    }

    @Override
    protected List<String> complete(CommandSender sender, String[] args) {
        String last = args.length == 0 ? "" : args[args.length - 1].toLowerCase(Locale.ROOT);
        List<String> out = List.of();
        if (args.length == 1) {
            out = HeroConfig.getAvailableNames().stream().filter(h -> !h.equals("default")).map(HeroConfig::commandName).sorted().toList();
        } else {
            String hero = HeroConfig.resolve(args[0]);
            YamlConfiguration live = HeroConfig.exists(hero) ? HeroConfig.getConfig(hero) : null;
            if (live == null) return List.of();
            if (args.length == 2) {
                ConfigurationSection skins = live.getConfigurationSection("skins");
                out = skins == null ? List.of() : new ArrayList<>(skins.getKeys(false));
            } else if (args.length == 3) {
                out = List.of("head", "chest", "legs", "boots", "weapon", "reset", "model", "set", "unset", "show");
            } else {
                String op = args[2].toLowerCase(Locale.ROOT), id = args[1].toLowerCase(Locale.ROOT);
                if (args.length == 4) {
                    out = switch (op) {
                        case "reset" -> PIECES;
                        case "model" -> texturesOf(hero);
                        case "set", "unset" -> paths(live, hero, id);
                        default -> List.of();
                    };
                    // long paths: only offer the next segment, so the list stays readable
                    if (op.equals("set") || op.equals("unset")) {
                        TreeSet<String> seg = new TreeSet<>();
                        for (String p : out) {
                            if (!p.toLowerCase(Locale.ROOT).startsWith(last)) continue;
                            int dot = p.indexOf('.', last.length());
                            seg.add(dot < 0 ? p : p.substring(0, dot + 1));
                        }
                        return new ArrayList<>(seg);
                    }
                } else if (args.length == 5 && op.equals("model")) {
                    out = List.of("reset");
                } else if (args.length == 5 && op.equals("set")) {
                    Object cur = live.get("skins." + id + "." + args[3]);
                    if (cur == null && args[3].startsWith("ability_visuals.")) {
                        String rest = args[3].substring("ability_visuals.".length());
                        cur = live.get("abilities." + rest);
                    }
                    out = cur != null && !(cur instanceof ConfigurationSection) ? List.of(String.valueOf(cur)) : List.of("<value>");
                }
            }
        }
        return out.stream().filter(o -> o.toLowerCase(Locale.ROOT).startsWith(last)).toList();
    }
}
