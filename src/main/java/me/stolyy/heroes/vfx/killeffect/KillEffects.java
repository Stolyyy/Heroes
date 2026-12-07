package me.stolyy.heroes.vfx.killeffect;

import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.game.GameManager;
import me.stolyy.heroes.hero.HeroConfig;
import me.stolyy.heroes.hero.HeroManager;
import me.stolyy.heroes.physics.Interactions;
import me.stolyy.heroes.progression.KillEffectShards;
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
    /**
     * Hero kill effects unlock at this hero level or from a Kill Effect Shard; plain general effects only from a shard
     * ({@link KillEffectShards}); the rest by their Smash level or rule.
     */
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
            Map.entry("shatteredice", "cryomancer"), Map.entry("missile", "tinman"), Map.entry("webbed", "spooderman"),
            Map.entry("fragout", "skullfire"), Map.entry("hellfire", "skullfire"), Map.entry("outofthinair", "voidcrawler"),
            Map.entry("vaporized", "karakot"), Map.entry("kon", "pochita"),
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

    /** Showpieces whose unlock is not decided yet: ops only. */
    private static final Set<String> SPECIAL_TBD = Set.of("shenron");

    /** Skin -> the effect {@link #autoPick} plays for it (hero id, skin test, effect id). */
    private record SkinEffect(String hero, Predicate<String> skin, String effect) {}

    private static final List<SkinEffect> SKIN_EFFECTS = List.of(
            new SkinEffect("skullfire", "crossbones"::equals, "shivermebones"),
            new SkinEffect("cryomancer", "sakuramancer"::equals, "springbloom"),
            new SkinEffect("spooderman", id -> {
                HeroSkin skin = CosmeticManager.resolveSkin("spooderman", id);
                return skin != null && skin.getRarity() == HeroSkin.Rarity.LEGENDARY;
            }, "spiderverseportal"));

    /** Special-unlock showpieces. */
    private static final Map<String, Rule> RULES = Map.ofEntries(
            Map.entry("knockoutko", atLeast(PlayerStats::totalKills, 300, "kills")),
            Map.entry("fogenvelop", atLeast(PlayerStats::totalKills, 500, "kills")),
            Map.entry("wantedposter", atLeast(PlayerStats::totalKills, 750, "kills")),
            Map.entry("quillink", atLeast(PlayerStats::totalKills, 1000, "kills")),
            Map.entry("plantfoodfeasting", atLeast(PlayerStats::totalKills, 1000, "kills")),
            Map.entry("decimation", atLeast(PlayerStats::totalKills, 2000, "kills")),
            Map.entry("abducted", atLeast(PlayerStats::voidKills, 50, "void-kills")),
            Map.entry("quicksand", atLeast(PlayerStats::voidKills, 100, "void-kills")),
            Map.entry("bubblybubble", atLeast(PlayerStats::totalDeaths, 400, "deaths")),
            Map.entry("arcadegameover", atLeast(PlayerStats::totalDeaths, 600, "deaths")),
            Map.entry("cultistritual", atLeast(PlayerStats::totalDeaths, 1000, "deaths")),
            Map.entry("sharkattack", atLeast(PlayerStats::totalWins, 75, "wins")),
            Map.entry("solarember", atLeast(PlayerStats::totalWins, 150, "wins")),
            Map.entry("popupbook", atLeast(s -> s.totalWins() + s.totalLosses(), 250, "games")),
            Map.entry("curtaincall", atLeast(s -> s.totalWins() + s.totalLosses(), 500, "games")),
            Map.entry("disintegration", damage(100_000)),
            Map.entry("midnightlord", damage(200_000)),
            Map.entry("tradingcard", new Rule(s -> shardSkins(s) >= 10,
                    id -> requirementText("shard-skins", Map.of("count", "10")))),
            Map.entry("featherscatter", new Rule(s -> heroesAt(s, 20) >= 1,
                    id -> requirementText("any-hero-level", Map.of("level", "20")))),
            Map.entry("ascendant", onHeroes(3, 20)),
            Map.entry("constellation", onHeroes(4, 10)),
            Map.entry("prismaticlight", onHeroes(5, 15)),
            Map.entry("tentaclegrasp", heroLevel("gravyjones", 5)),
            Map.entry("ashestoashes", heroLevel("tinmanator", 15)),
            Map.entry("comicpanel", heroLevel("redpool", 20)),
            Map.entry("outofthinair", heroLevel("voidcrawler", 20)),
            Map.entry("jadecrystallize", new Rule(KillEffects::rankOne, id -> requirementText("rank-one", Map.of()))),
            // Skin-unlocked effects: owning the skin unlocks the effect (usable on any hero).
            Map.entry("springbloom", ownsSkin("cryomancer", "sakuramancer")),
            Map.entry("shivermebones", ownsSkin("skullfire", "crossbones")),
            Map.entry("spiderverseportal", new Rule(s -> ownsLegendarySkin(s, "spooderman"),
                    id -> requirementText("own-legendary-skin", Map.of("hero", HeroConfig.formatName("spooderman"))))));

    private static Rule damage(int min) {
        return new Rule(s -> s.totalDamage() >= min,
                id -> requirementText("damage", Map.of("count", String.format(Locale.US, "%,d", min))));
    }

    /** Owning {@code skinId} of {@code hero}; the text names the skin as configured (its id if the skin is not loaded). */
    private static Rule ownsSkin(String hero, String skinId) {
        return new Rule(s -> s.ownsSkin(hero, skinId), id -> {
            HeroSkin skin = CosmeticManager.findSkin(hero, skinId);
            return requirementText("own-skin", Map.of(
                    "skin", skin != null ? skin.getDisplayName() : skinId,
                    "hero", HeroConfig.formatName(hero)));
        });
    }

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

        register(new MissileKillEffect());  // Tinman
        register(new WebbedKillEffect());   // Spooderman
        register(new FragOutKillEffect());  // Skullfire (replaced Hellfire, which is kept in the code)
        register(new ShiverMeBonesKillEffect()); // Skullfire's Crossbones skin
        register(new ThinAirKillEffect());   // Voidcrawler
        register(new KonKillEffect());      // Pokita (Chainsaw Man)
        register(new ScopedKillEffect());   // Railgunner
        register(new KrakenKillEffect());   // Gravy Jones
        register(new PincushionKillEffect());  // GreenHood
        register(new SoulBurstKillEffect());   // Bug (Hollow Knight)
        register(new PartysOverKillEffect());  // Cake Monster
        register(new TurretKillEffect());      // Punishgers
        register(new SnapKillEffect());        // general, unlocks at Smash level 80
        register(new UnworthyKillEffect());    // general, unlocks at Smash level 100
        register(new TradingCardKillEffect());  // general showpiece
        register(new PopUpBookKillEffect());    // general showpiece
        register(new CurtainCallKillEffect());  // general showpiece
        register(new WantedPosterKillEffect()); // general showpiece
        register(new ShenronKillEffect());      // the Eternal Dragon (ops only until its unlock is decided)
        TerminatorKillEffects.all().forEach(KillEffects::register); // Tinmanator
        RosterKillEffects.all().forEach(KillEffects::register);     // Botmon, Bulk, Flush, Marauder, Mr Monster, Shoop, Redpool
        register(new ShieldGuillotineKillEffect());                 // Sgt
        PugKillEffects.all().forEach(KillEffects::register);        // Pug
        BasicKillEffects.all().forEach(KillEffects::register);      // general
        FunKillEffects.all().forEach(KillEffects::register);        // fireworks, color splash
        ModelKillEffects.all().forEach(KillEffects::register);      // animated-model effects

        KillFx.cleanupLeftovers();
    }

    /** Clears caches, tracked ground state, active model mannequins, and lingering kill-effect entities on disable. */
    public static void shutdown() {
        lastGround.clear();
        previewCooldowns.clear();
        ModelKillEffects.clear();
        ShardPullAnimation.stopAll();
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

    /** The "Auto" pick, stored like an effect id: plays what {@link #autoPick} chooses at each kill. */
    public static final String AUTO = "auto";

    /**
     * The player's stored pick: a registered kill effect id, {@link #AUTO}, or null if none is equipped. An equipped
     * effect the player may not see (its hero went admin-only or was removed, or they lost op) reads as none; the
     * stored choice is kept so it returns if the effect becomes visible again.
     */
    public static @Nullable String selectedId(Player player) {
        if (!Interactions.isRealPlayer(player)) return null;
        String stored = PlayerStatsManager.getStats(player).selectedKillEffect();
        if (AUTO.equals(stored)) return AUTO;
        KillEffect effect = get(stored);
        return effect != null && isVisibleTo(player, effect) ? effect.id() : null;
    }

    /**
     * What Auto plays for {@code player} right now: the effect their equipped skin goes with, else one of their
     * current hero's own effects, else a random effect they have unlocked (null if they have none).
     */
    public static @Nullable KillEffect autoPick(Player player) {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        String heroName = HeroManager.getHeroName(player);
        if (heroName != null) {
            String hero = heroName.toLowerCase(Locale.ROOT);
            HeroSkin skin = CosmeticManager.resolveEffectiveSkin(player, hero);
            String skinId = skin != null ? skin.getId() : "default";
            for (SkinEffect skinEffect : SKIN_EFFECTS) {
                if (!skinEffect.hero().equals(hero) || !skinEffect.skin().test(skinId)) continue;
                KillEffect effect = EFFECTS.get(skinEffect.effect());
                if (effect != null && isUnlocked(player, effect)) return effect;
            }
            List<KillEffect> own = new ArrayList<>();
            for (Map.Entry<String, String> entry : HERO_OF.entrySet()) {
                KillEffect effect = EFFECTS.get(entry.getKey());
                if (entry.getValue().equals(hero) && effect != null && isUnlocked(player, effect)) own.add(effect);
            }
            if (!own.isEmpty()) return own.get(random.nextInt(own.size()));
        }
        List<KillEffect> any = new ArrayList<>();
        for (KillEffect effect : EFFECTS.values()) {
            if (isUnlocked(player, effect)) any.add(effect);
        }
        return any.isEmpty() ? null : any.get(random.nextInt(any.size()));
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

    /** Owns at least one legendary skin of {@code hero}. */
    private static boolean ownsLegendarySkin(PlayerStats s, String hero) {
        for (HeroSkin skin : CosmeticManager.selectableSkins(hero)) {
            if (skin.getRarity() == HeroSkin.Rarity.LEGENDARY && s.ownsSkin(hero, skin.getId())) return true;
        }
        return false;
    }

    /** How many rare/legendary skins (the ones Skin Shards give) they own, over every hero. */
    private static int shardSkins(PlayerStats s) {
        int n = 0;
        for (String h : HeroConfig.getAvailableNames()) {
            for (HeroSkin skin : CosmeticManager.selectableSkins(h)) {
                if (skin.getRarity() != null && s.ownsSkin(h, skin.getId())) n++;
            }
        }
        return n;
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
        return player.isOp() || hasEarned(player, effect); // ops can try every effect
    }

    /**
     * {@link #isUnlocked} without the ops pass: what the player's own progress and shards have opened. Kill Effect
     * Shards hand effects out by this, so an op's shards still have a pool and an op owns what they win.
     */
    public static boolean hasEarned(Player player, KillEffect effect) {
        if (isAdminOnly(effect) || SPECIAL_TBD.contains(effect.id())) return false;
        PlayerStats stats = PlayerStatsManager.getStats(player);
        if (stats.ownsKillEffect(effect.id())) return true; // won from a Kill Effect Shard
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
        if (hero == null) return false; // a plain general effect opens only by owning it
        return stats.getHeroLevelValue(hero) >= HERO_UNLOCK_LEVEL;
    }

    /**
     * True when something other than owning it or its hero's level opens {@code effect}: an every-hero level, a Smash
     * level, a milestone or skin rule, or ops only until its unlock is decided.
     */
    public static boolean hasSpecialUnlock(KillEffect effect) {
        String id = effect.id();
        return ALL_HEROES_LEVEL.containsKey(id) || SMASH_LEVEL.containsKey(id) || RULES.containsKey(id)
                || SPECIAL_TBD.contains(id);
    }

    /** What unlocks {@code effect}, for the "Locked: ..." texts, naming a Kill Effect Shard when the shard pool has it. */
    public static String requirement(KillEffect effect) {
        String earned = earnedRequirement(effect);
        boolean shard = KillEffectShards.inPool(effect);
        if (earned == null) return requirementText(shard ? "shard" : "special", Map.of());
        return shard ? requirementText("or-shard", Map.of("requirement", earned)) : earned;
    }

    /** What unlocks {@code effect} besides owning it, or null for a plain general effect (owning it is the only way). */
    private static @Nullable String earnedRequirement(KillEffect effect) {
        Integer all = ALL_HEROES_LEVEL.get(effect.id());
        if (all != null) return requirementText("every-hero-level", Map.of("level", String.valueOf(all)));
        Integer smash = SMASH_LEVEL.get(effect.id());
        if (smash != null) return requirementText("smash-level", Map.of("level", String.valueOf(smash)));
        Rule rule = RULES.get(effect.id());
        if (rule != null) return rule.text().apply(effect.id());
        if (SPECIAL_TBD.contains(effect.id())) return requirementText("special", Map.of());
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
            KillEffect effect = AUTO.equals(effectId) ? autoPick(p) : get(effectId);
            if (effect == null || !isUnlocked(p, effect)) return;
            effectId = effect.id();
            KillFx.owner = p;
            KillFx.spawned = new ArrayList<>();
            try {
                play(effect, victim, isVoidKill);
            } finally {
                KillFx.owner = null;
                KillFx.spawned = null;
            }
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
     * Plays an effect just won from a Kill Effect Shard in front of {@code player} whatever their preview cooldown (the
     * win is the reveal), and restarts the cooldown so a preview cannot pile on top. Returns the previewed hero's name.
     */
    public static String playReveal(Player player, KillEffect effect) {
        previewCooldowns.put(player.getUniqueId(), System.currentTimeMillis() + PREVIEW_COOLDOWN_MS);
        return previewInFront(player, effect, false);
    }

    /**
     * Plays {@code effect} at {@code at} for a preview on a body dressed as a random public hero from cached
     * {@link HeroConfig}. Returns the previewed hero's display name.
     */
    public static String preview(KillEffect effect, Player viewer, Location at, Vector velocity) {
        String hero = randomHero();
        KillFx.previewGear = heroGear(hero);
        KillFx.owner = viewer;
        KillFx.previewHero = hero;
        KillFx.spawned = new ArrayList<>();
        try {
            effect.play(viewer, at, velocity);
        } finally {
            KillFx.previewGear = null;
            KillFx.owner = null;
            KillFx.previewHero = null;
            KillFx.spawned = null;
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
