package me.stolyy.heroes.vfx.cosmetic;

import me.stolyy.heroes.hero.HeroConfig;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Skins that borrow another skin's models. A skin with {@code model_skin: <id>} (every {@code /addskin} skin has
 * {@code model_skin: default}) has no {@code <hero>_<texture>_<skin>} cases of its own in the pack, so every model key
 * built for it - ability models, projectiles, kill effect props - uses {@code <id>}'s instead of falling back to a
 * plain sponge/stone. Its worn items (head, armor, weapon) come from the items it stored, not from these keys.
 */
public final class ModelSkinAliases {
    /** "hero|skin" (hero as config key, asset key and display name) -> the skin whose models it uses. */
    private static final Map<String, String> ALIAS = new ConcurrentHashMap<>();
    /** "hero|skin|texture" -> a model set with {@code /editskin <hero> <skin> model <texture>}. */
    private static final Map<String, Model> MODELS = new ConcurrentHashMap<>();

    /** A per-skin model swap: the CustomModelData string and the item model to render it with. */
    public record Model(String key, String itemModel) {}

    private ModelSkinAliases() {}

    /** Re-reads every hero's {@code model_skin} and {@code models} entries (after hero configs load or reload). */
    public static void rebuild() {
        ALIAS.clear();
        MODELS.clear();
        for (String hero : HeroConfig.getAvailableNames()) {
            YamlConfiguration config = HeroConfig.getConfig(hero);
            ConfigurationSection skins = config != null ? config.getConfigurationSection("skins") : null;
            if (skins == null) continue;
            for (String id : skins.getKeys(false)) {
                ConfigurationSection models = skins.getConfigurationSection(id + ".models");
                if (models != null) for (String tex : models.getKeys(false)) {
                    String key = models.getString(tex + ".key"), itemModel = models.getString(tex + ".item_model");
                    if ((key == null || key.isBlank()) && (itemModel == null || itemModel.isBlank())) continue;
                    Model m = new Model(key == null || key.isBlank() ? null : key.toLowerCase(Locale.ROOT),
                            itemModel == null || itemModel.isBlank() ? null : itemModel.toLowerCase(Locale.ROOT));
                    String suffix = "|" + id.toLowerCase(Locale.ROOT) + "|" + tex.toLowerCase(Locale.ROOT);
                    for (String h : new String[]{hero, HeroConfig.assetKey(hero), HeroConfig.formatName(hero)})
                        MODELS.put(h.toLowerCase(Locale.ROOT) + suffix, m);
                }
                String base = skins.getString(id + ".model_skin");
                if (base == null || base.isBlank() || base.equalsIgnoreCase(id)) continue;
                String skin = id.toLowerCase(Locale.ROOT), to = base.toLowerCase(Locale.ROOT);
                put(hero, skin, to);
                put(HeroConfig.assetKey(hero), skin, to);
                put(HeroConfig.formatName(hero), skin, to);
            }
        }
    }

    private static void put(String hero, String skin, String base) {
        ALIAS.put(hero.toLowerCase(Locale.ROOT) + "|" + skin, base);
    }

    /** The skin id to use in a model key for {@code hero}'s {@code skin}. */
    public static String map(String hero, String skin) {
        if (ALIAS.isEmpty() || hero == null || skin == null) return skin;
        String base = ALIAS.get(hero.toLowerCase(Locale.ROOT) + "|" + skin.toLowerCase(Locale.ROOT));
        return base != null ? base : skin;
    }

    /** The model {@code /editskin} set for this hero/texture/skin, or null to use the pack's own key. */
    public static Model model(String hero, String texture, String skin) {
        if (MODELS.isEmpty() || hero == null || texture == null || skin == null) return null;
        return MODELS.get(hero.toLowerCase(Locale.ROOT) + "|" + skin.toLowerCase(Locale.ROOT) + "|"
                + texture.toLowerCase(Locale.ROOT));
    }
}
