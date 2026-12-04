package me.stolyy.heroes.vfx.killeffect;

import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.game.GameManager;
import me.stolyy.heroes.hero.HeroConfig;
import me.stolyy.heroes.physics.Interactions;
import me.stolyy.heroes.progression.PlayerStats;
import me.stolyy.heroes.progression.PlayerStatsManager;
import me.stolyy.heroes.util.ErrorReporter;
import me.stolyy.heroes.util.GameConfigManager;
import me.stolyy.heroes.vfx.cosmetic.CosmeticManager;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.ItemBuilder;
import me.stolyy.heroes.vfx.ui.GuiText;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.ToDoubleFunction;

/**
 * Kill effects: cosmetic death animations players pick ({@code /killeffect}) that play on final-stock eliminations
 * and match-ending kills. Choices persist in {@link PlayerStats} via {@link PlayerStatsManager}.
 *
 * <p>Void/OOB kills, and kills landed mid-fall over nothing, play at the victim's last solid ground location in the
 * same world so the animation is visible.
 */
public final class KillEffects {
    /** Hero kill effects unlock at this hero level; general effects are open unless gated by Smash level or a rule. */
    public static final int HERO_UNLOCK_LEVEL = 10;

    private static final long PREVIEW_COOLDOWN_MS = 5_000L;

    /** Every registered effect, in menu order, keyed by lowercase id. */
    private static final Map<String, KillEffect> EFFECTS = new LinkedHashMap<>();
    /** Where each active-match participant (player or bot) last stood on solid ground, for void-kill placement. */
    private static final Map<UUID, Location> lastGround = new ConcurrentHashMap<>();
    /** Per-player preview cooldown expiry epoch ms. */
    private static final Map<UUID, Long> previewCooldowns = new ConcurrentHashMap<>();

    /** A kill effect: plays on a copy of the victim at {@code at}; {@code velocity} is how they were moving. */
    public interface KillEffect {
        String id();
        String displayName();
        void play(LivingEntity victim, Location at, Vector velocity);
    }

    /** Effect id -> the hero id ({@code heroes/<id>.yml}) tied to this effect. */
    private static final Map<String, String> HERO_OF = Map.ofEntries(
            Map.entry("freeze", "cryomancer"), Map.entry("missile", "tinman"), Map.entry("webbed", "spooderman"),
            Map.entry("fragout", "skullfire"), Map.entry("hellfire", "skullfire"), Map.entry("swallowed", "voidcrawler"),
            Map.entry("markofdeath", "voidcrawler"), Map.entry("vaporized", "karakot"), Map.entry("kon", "pochita"),
            Map.entry("scoped", "railgunner"), Map.entry("shieldguillotine", "sgt"),
            Map.entry("hitandrun", "botmon"), Map.entry("carcrush", "bulk"), Map.entry("masspunch", "flush"),
            Map.entry("sabertoss", "marauder"), Map.entry("monsterdoor", "mrmonster"), Map.entry("immafirin", "shoop"),
            Map.entry("pincushion", "greenhood"), Map.entry("partysover", "cakemonster"), Map.entry("comicpanel", "redpool"),
            Map.entry("timedisplacement", "tinmanator"), Map.entry("liquidmetal", "tinmanator"), Map.entry("ashestoashes", "tinmanator"),
            Map.entry("sentry", "punishgers"), Map.entry("kraken", "gravyjones"), Map.entry("tentaclegrasp", "gravyjones"),
            Map.entry("soulburst", "bug"), Map.entry("dogpile", "pug"), Map.entry("walkies", "pug"),
            Map.entry("funeral", "pug"), Map.entry("fetch", "pug"));

    /** General effects that require a Smash level (effect id -> level). */
    private static final Map<String, Integer> SMASH_LEVEL = Map.of("snap", 80, "unworthy", 100, "northstarrecalls", 150);

    /** Effects that require every non-admin hero at a level (effect id -> level). */
    private static final Map<String, Integer> ALL_HEROES_LEVEL = Map.of("colorsplash", 5);

    /**
     * A special unlock: the check, and its "Locked - reach ..." text for the effect id (built from
     * {@code kill-effects.requirements.*} in messages.yml when shown, so a reload picks up new wording).
     */
    private record Rule(Predicate<PlayerStats> test, Function<String, String> text) {}

    private static final int DISINTEGRATION_DAMAGE = 100_000;

    /** Special-unlock showpieces. */
    private static final Map<String, Rule> RULES = Map.ofEntries(
            Map.entry("knockoutko", atLeast(PlayerStats::totalKills, 300, "kills")),
            Map.entry("quillink", atLeast(PlayerStats::totalKills, 1000, "kills")),
            Map.entry("plantfoodfeasting", atLeast(PlayerStats::totalKills, 1000, "kills")),
            Map.entry("fogenvelop", atLeast(PlayerStats::totalKills, 500, "kills")),
            Map.entry("quicksand", atLeast(PlayerStats::voidKills, 100, "void-kills")),
            Map.entry("bubblybubble", atLeast(PlayerStats::totalDeaths, 400, "deaths")),
            Map.entry("arcadegameover", atLeast(PlayerStats::totalDeaths, 600, "deaths")),
            Map.entry("shark", atLeast(PlayerStats::totalWins, 150, "wins")),
            Map.entry("sharkattack", atLeast(PlayerStats::totalWins, 75, "wins")),
            Map.entry("disintegration", new Rule(s -> s.totalDamage() >= DISINTEGRATION_DAMAGE,
                    id -> requirementText("damage", Map.of("count", String.format(Locale.US, "%,d", DISINTEGRATION_DAMAGE))))),
            Map.entry("featherscatter", new Rule(s -> heroesAt(s, 20) >= 1,
                    id -> requirementText("any-hero-level", Map.of("level", "20")))),
            Map.entry("constellation", onHeroes(4, 10)),
            Map.entry("tentaclegrasp", heroLevel("gravyjones", 5)),
            Map.entry("ashestoashes", heroLevel("tinmanator", 15)),
            Map.entry("prismaticlight", onHeroes(5, 15)),
            Map.entry("jadecrystallize", new Rule(KillEffects::rankOne, id -> requirementText("rank-one", Map.of()))));

    private static Rule atLeast(ToDoubleFunction<PlayerStats> stat, int min, String key) {
        return new Rule(s -> stat.applyAsDouble(s) >= min, id -> requirementText(key, Map.of("count", String.valueOf(min))));
    }

    private static Rule onHeroes(int count, int level) {
        return new Rule(s -> heroesAt(s, level) >= count,
                id -> requirementText("heroes-level", Map.of("count", String.valueOf(count), "level", String.valueOf(level))));
    }

    /** A level on the effect's own hero, named by its {@link #heroLabel} (the hero may not be loaded). */
    private static Rule heroLevel(String hero, int level) {
        return new Rule(s -> s.getHeroLevelValue(hero) >= level,
                id -> requirementText("hero-level", Map.of("hero", heroLabel(id), "level", String.valueOf(level))));
    }

    private static String requirementText(String key, Map<String, String> vars) {
        return GuiText.raw("kill-effects.requirements." + key, vars);
    }

    private KillEffects() {}

    public static void init(Heroes plugin) {
        EFFECTS.clear();
        // Kill-effect arrows (Pincushion) fly for real: they pass through bodies and players instead of hitting them.
        plugin.getServer().getPluginManager().registerEvents(new Listener() {
            @EventHandler(ignoreCancelled = true)
            public void onHit(ProjectileHitEvent e) {
                if (e.getHitEntity() != null && e.getEntity().getPersistentDataContainer().has(KillFx.TAG)) {
                    e.setCancelled(true);
                }
            }
        }, plugin);

        register(new FreezeKillEffect());   // Cryomancer
        register(new MissileKillEffect());  // Tinman
        register(new WebbedKillEffect());   // Spooderman
        register(new FragOutKillEffect());  // Skullfire (replaced Hellfire, which is kept in the code)
        register(new SwallowedKillEffect()); // Voidcrawler
        register(new KonKillEffect());      // Pokita (Chainsaw Man)
        register(new ScopedKillEffect());   // Railgunner
        register(new KrakenKillEffect());   // Gravy Jones
        register(new MarkOfDeathKillEffect()); // Voidcrawler
        register(new PincushionKillEffect());  // GreenHood
        register(new SoulBurstKillEffect());   // Bug (Hollow Knight)
        register(new PartysOverKillEffect());  // Cake Monster
        register(new TurretKillEffect());      // Punishgers
        register(new SnapKillEffect());        // general, unlocks at Smash level 80
        register(new UnworthyKillEffect());    // general, unlocks at Smash level 100
        TerminatorKillEffects.all().forEach(KillEffects::register); // Tinmanator
        RosterKillEffects.all().forEach(KillEffects::register);     // Botmon, Bulk, Flush, Marauder, Mr Monster, Shoop, Redpool
        register(new ShieldGuillotineKillEffect());                 // Sgt
        PugKillEffects.all().forEach(KillEffects::register);        // Pug
        BasicKillEffects.all().forEach(KillEffects::register);      // general
        FunKillEffects.all().forEach(KillEffects::register);        // wrecking ball, fireworks, color splash, ...
        ModelKillEffects.all().forEach(KillEffects::register);      // animated-model effects

        KillFx.cleanupLeftovers();
    }

    /** Clears caches, tracked ground state, active model mannequins, and lingering kill-effect entities on disable. */
    public static void shutdown() {
        lastGround.clear();
        previewCooldowns.clear();
        ModelKillEffects.clear();
        BbAnimation.clearCache();
        KillFx.cleanupLeftovers();
        EFFECTS.clear();
    }

    private static void register(KillEffect effect) {
        EFFECTS.put(effect.id(), effect);
    }

    public static Set<String> ids() {
        return EFFECTS.keySet();
    }

    /** All registered effects, in menu order. */
    public static Collection<KillEffect> all() {
        return EFFECTS.values();
    }

    public static @Nullable KillEffect get(@Nullable String id) {
        return id == null ? null : EFFECTS.get(id.toLowerCase(Locale.ROOT));
    }

    /**
     * The player's currently equipped registered kill effect id, or null if none is equipped. An equipped effect the
     * player may not see (its hero went admin-only or was removed, or they lost op) reads as none; the stored choice
     * is kept so it returns if the effect becomes visible again.
     */
    public static @Nullable String selectedId(Player player) {
        if (!Interactions.isRealPlayer(player)) return null;
        KillEffect effect = get(PlayerStatsManager.getStats(player).selectedKillEffect());
        return effect != null && isVisibleTo(player, effect) ? effect.id() : null;
    }

    /** Picks a kill effect ({@code null} = none) and stores it on the player's {@link PlayerStats}. */
    public static void select(Player player, @Nullable String id) {
        if (!Interactions.isRealPlayer(player)) return;
        PlayerStatsManager.getStats(player).setSelectedKillEffect(id == null ? null : id.toLowerCase(Locale.ROOT));
    }

    /** The hero id tied to {@code effect}, or null for a general effect. */
    public static @Nullable String heroOf(KillEffect effect) {
        return HERO_OF.get(effect.id());
    }

    /** True when {@code effect} belongs to a hero that is admin-only or not loaded in the current roster. */
    public static boolean isAdminOnly(KillEffect effect) {
        String hero = heroOf(effect);
        return hero != null && (!HeroConfig.exists(hero) || HeroConfig.isAdminOnly(hero));
    }

    /** True when {@code player} should see {@code effect} in the menu and command completions. */
    public static boolean isVisibleTo(Player player, KillEffect effect) {
        return !isAdminOnly(effect) || player.isOp();
    }

    private static int heroesAt(PlayerStats s, int level) {
        int n = 0;
        for (String h : roster()) if (s.getHeroLevelValue(h) >= level) n++;
        return n;
    }

    private static boolean rankOne(PlayerStats s) {
        String name = s.lastKnownName();
        return name != null && PlayerStatsManager.isRankOneInAnyRankedMode(name);
    }

    /** Non-admin-only heroes loaded in {@link HeroConfig}. */
    private static List<String> roster() {
        List<String> out = new ArrayList<>();
        for (String h : HeroConfig.getAvailableNames()) {
            if (!h.equals("default") && !HeroConfig.isAdminOnly(h)) out.add(h);
        }
        return out;
    }

    /**
     * Checks whether {@code player} meets the unlock requirement for {@code effect}.
     * Uses read-only hero level lookups to avoid mutating {@link PlayerStats#heroLevels()} during GUI/tick reads.
     */
    public static boolean isUnlocked(Player player, KillEffect effect) {
        if (isAdminOnly(effect) && !player.isOp()) return false;
        PlayerStats stats = PlayerStatsManager.getStats(player);
        Integer all = ALL_HEROES_LEVEL.get(effect.id());
        if (all != null) {
            List<String> publicRoster = roster();
            if (publicRoster.isEmpty()) return false;
            for (String h : publicRoster) {
                if (stats.getHeroLevelValue(h) < all) return false;
            }
            return true;
        }
        Integer smash = SMASH_LEVEL.get(effect.id());
        if (smash != null) return stats.smashLevel() >= smash;
        Rule rule = RULES.get(effect.id());
        if (rule != null) return rule.test().test(stats);
        String hero = heroOf(effect);
        if (hero == null) return true;
        return stats.getHeroLevelValue(hero) >= HERO_UNLOCK_LEVEL;
    }

    /** What unlocks {@code effect}, for "Locked - reach ..." text, or null if always open. */
    public static @Nullable String requirement(KillEffect effect) {
        Integer all = ALL_HEROES_LEVEL.get(effect.id());
        if (all != null) return requirementText("every-hero-level", Map.of("level", String.valueOf(all)));
        Integer smash = SMASH_LEVEL.get(effect.id());
        if (smash != null) return requirementText("smash-level", Map.of("level", String.valueOf(smash)));
        Rule rule = RULES.get(effect.id());
        if (rule != null) return rule.text().apply(effect.id());
        String hero = heroOf(effect);
        if (hero == null) return null;
        return requirementText("hero-level", Map.of("hero", HeroConfig.formatName(hero), "level", String.valueOf(HERO_UNLOCK_LEVEL)));
    }

    /** The hero label a hero effect is grouped and introduced under ({@code kill-effects.effects.<id>.hero}). */
    public static String heroLabel(KillEffect effect) {
        return heroLabel(effect.id());
    }

    private static String heroLabel(String effectId) {
        return GameConfigManager.getMessageString("kill-effects.effects." + effectId + ".hero");
    }

    /** Records an active-match participant's solid ground spot (players and bots alike) for void-kill placement. */
    public static void recordGround(LivingEntity entity) {
        if (entity.isDead()) return;
        if (entity instanceof Player p && p.getGameMode() == GameMode.SPECTATOR) return;
        Location loc = entity.getLocation();
        if (!loc.isWorldLoaded()) return;
        if (entity.isOnGround() && KillFx.onSolid(loc)) {
            lastGround.put(entity.getUniqueId(), loc.clone());
        }
    }

    /** Drops cached ground position for a participant leaving or finishing a match. */
    public static void clearGround(UUID entityId) {
        lastGround.remove(entityId);
    }

    /** Drops all transient per-player state on disconnect. */
    public static void clearPlayer(UUID playerId) {
        lastGround.remove(playerId);
        previewCooldowns.remove(playerId);
    }

    /**
     * Plays the killer's equipped kill effect on {@code victim} if unlocked and valid. Runs inside death handling
     * before elimination, so any failure is reported through {@link ErrorReporter} and never propagates: a broken
     * cosmetic must not leave the victim un-eliminated.
     */
    public static void onKill(@Nullable Entity killer, LivingEntity victim, boolean isVoidKill) {
        String effectId = null;
        try {
            if (!(killer instanceof Player p) || !Interactions.isRealPlayer(p)) return;
            effectId = selectedId(p);
            KillEffect effect = get(effectId);
            if (effect == null || !isUnlocked(p, effect)) return;
            play(effect, victim, isVoidKill);
        } catch (RuntimeException e) {
            ErrorReporter.report("Kill effect '" + effectId + "' failed on " + victim.getName(), e);
        }
    }

    /**
     * Plays {@code effect} on {@code victim} at their position, or at their last solid ground spot when they died in
     * the void ({@code isVoidKill}, the authoritative out-of-bounds flag) or were finished mid-fall over nothing.
     */
    private static void play(KillEffect effect, LivingEntity victim, boolean isVoidKill) {
        Location at = victim.getLocation().clone();
        if (!at.isWorldLoaded()) return;
        Vector velocity = victim.getVelocity().clone();
        if (isVoidKill || fellIntoVoid(victim.getUniqueId(), at)) {
            Location ground = lastGround.get(victim.getUniqueId());
            if (ground == null || !ground.isWorldLoaded() || !ground.getWorld().equals(at.getWorld())) return;
            at = ground.clone();
            velocity = new Vector();
        }
        effect.play(victim, at, velocity);
    }

    /**
     * Placement only (the void-kill statistic uses the authoritative flag): below the world floor, or more than 6
     * blocks under their last ground spot with nothing solid anywhere beneath them. {@code at} must be in a loaded world.
     */
    private static boolean fellIntoVoid(UUID victimId, Location at) {
        World world = at.getWorld();
        int floor = world.getMinHeight();
        if (at.getY() < floor) return true;
        Location ground = lastGround.get(victimId);
        if (ground != null && ground.isWorldLoaded() && ground.getWorld().equals(world) && at.getY() > ground.getY() - 6) {
            return false;
        }
        for (int y = Math.min(at.getBlockY(), world.getMaxHeight() - 1); y >= floor; y--) {
            if (world.getBlockAt(at.getBlockX(), y, at.getBlockZ()).getType().isSolid()) return false;
        }
        return true;
    }

    /**
     * Whether {@code player} may preview right now (not in a match, not on preview cooldown). Sends the refusal
     * message and returns false when blocked; starts no cooldown.
     */
    public static boolean canPreview(Player player) {
        if (GameManager.isPlayerInGame(player)) {
            player.sendMessage(GameConfigManager.getMessage("kill-effects.preview.in-match"));
            return false;
        }
        long now = System.currentTimeMillis();
        Long until = previewCooldowns.get(player.getUniqueId());
        if (until != null && now < until) {
            long secs = Math.max(1, (until - now + 999) / 1000);
            player.sendMessage(GameConfigManager.getMessage("kill-effects.preview.cooldown", Map.of("seconds", String.valueOf(secs))));
            return false;
        }
        return true;
    }

    /**
     * Checks {@link #canPreview} before playing a preview 3 blocks in front of {@code player} and starting the cooldown.
     * Returns {@code null} when blocked; otherwise returns the previewed hero's display name.
     */
    public static @Nullable String tryPreviewInFront(Player player, KillEffect effect, boolean air) {
        if (!canPreview(player)) return null;
        previewCooldowns.put(player.getUniqueId(), System.currentTimeMillis() + PREVIEW_COOLDOWN_MS);
        return previewInFront(player, effect, air);
    }

    /**
     * Plays {@code effect} at {@code at} for a preview on a body dressed as a random public hero from cached
     * {@link HeroConfig}. Returns the previewed hero's display name.
     */
    public static String preview(KillEffect effect, Player viewer, Location at, Vector velocity) {
        String hero = randomHero();
        KillFx.previewGear = heroGear(hero);
        try {
            effect.play(viewer, at, velocity);
        } finally {
            KillFx.previewGear = null;
        }
        return HeroConfig.formatName(hero);
    }

    private static String randomHero() {
        List<String> publicRoster = roster();
        if (publicRoster.isEmpty()) return "bulk";
        return publicRoster.get(ThreadLocalRandom.current().nextInt(publicRoster.size()));
    }

    /** Previews {@code effect} 3 blocks in front of {@code player}, facing them (from {@code air}: 6 blocks up). */
    public static String previewInFront(Player player, KillEffect effect, boolean air) {
        Location loc = player.getLocation();
        double yawRad = Math.toRadians(loc.getYaw());
        Vector forward = new Vector(-Math.sin(yawRad), 0, Math.cos(yawRad));
        Location at = loc.clone().add(forward.multiply(3));
        at.setYaw(loc.getYaw() + 180f);
        at.setPitch(0f);
        if (air) at.add(0, 6, 0);
        return preview(effect, player, at, air ? new Vector(0, 0.2, 0) : new Vector());
    }

    /** A hero's default look from cached {@link HeroConfig} via {@link CosmeticManager} (no disk I/O). */
    static ItemStack[] heroGear(String hero) {
        ItemStack[] gear = new ItemStack[6];
        HeroSkin skin = CosmeticManager.findSkin(hero, "default");
        if (skin != null) {
            Map<EquipmentSlot, ItemStack> armor = CosmeticManager.buildArmorEquipment(hero, skin);
            gear[0] = armor.get(EquipmentSlot.HEAD);
            gear[1] = armor.get(EquipmentSlot.CHEST);
            gear[2] = armor.get(EquipmentSlot.LEGS);
            gear[3] = armor.get(EquipmentSlot.FEET);
            gear[4] = CosmeticManager.buildPrimaryItem(hero, skin);
            return gear;
        }
        String asset = HeroConfig.assetKey(hero);
        gear[0] = ItemBuilder.from(Material.SPONGE).modelData(asset, "head", "default").build();
        gear[1] = new ItemStack(Material.LEATHER_CHESTPLATE);
        gear[2] = new ItemStack(Material.LEATHER_LEGGINGS);
        gear[3] = new ItemStack(Material.LEATHER_BOOTS);
        gear[4] = ItemBuilder.from(Material.STICK).modelData(asset, "item", "default").build();
        return gear;
    }
}
