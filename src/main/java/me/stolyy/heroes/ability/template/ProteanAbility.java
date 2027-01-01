package me.stolyy.heroes.ability.template;

import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.ability.Ability;
import me.stolyy.heroes.ability.AbilityType;
import me.stolyy.heroes.ability.Ammo;
import me.stolyy.heroes.ability.Cooldown;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.HeroBuilder;
import me.stolyy.heroes.hero.HeroManager;
import me.stolyy.heroes.physics.WallDetection;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.CosmeticManager;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Multi-form ability template ({@code type: protean}) supporting both player-selected modes
 * ({@code SELECTED}, {@code FOLLOW}) and cast-time contextual forms ({@code GROUNDED},
 * {@code AIM_PITCH}, {@code SNEAKING}) under one {@code forms:} YAML layout.
 */
public class ProteanAbility extends CompositeAbility {
    public enum SelectMode { SELECTED, FOLLOW, GROUNDED, AIM_PITCH, SNEAKING }
    public enum CooldownMode { PER_FORM, SHARED }

    private static final Set<String> GROUNDED_KEYS = Set.of("ground", "air");
    private static final Set<String> AIM_PITCH_KEYS = Set.of("up", "neutral", "down");
    private static final Set<String> SNEAKING_KEYS = Set.of("sneaking", "standing");

    private final SelectMode selectMode;
    private final CooldownMode cooldownMode;
    private final boolean resetOnRespawn;
    private final int swapTicks;

    // Selector-specific config
    private final @Nullable String followSlot;
    private final double groundProximity;
    private final boolean sneakForcesAir;
    private final double lookUpForcesAirDeg;
    private final double upPitchMax;
    private final double downPitchMin;
    private final @Nullable String configuredDefaultForm;
    private final @Nullable String configuredBotForm;

    private final LinkedHashMap<String, BaseAbility> forms = new LinkedHashMap<>();
    private final List<String> formKeys = new ArrayList<>();
    private final Map<String, String> heldTextures = new LinkedHashMap<>();
    // FOLLOW selector: target form key -> follower form key
    private final Map<String, String> followMapping = new LinkedHashMap<>();
    private final List<Consumer<Hero>> swapListeners = new ArrayList<>();

    private int defaultFormIndex = 0;
    private int selectedIndex = 0;
    private @Nullable ProteanAbility followTarget;
    private boolean formsLoaded = false;
    // Form whose windup + active phase this slot's own cooldown is held through (opt-in, see holdsCooldownThroughForm).
    private @Nullable BaseAbility cooldownHeldBy;

    public ProteanAbility(ConfigurationSection config, HeroSkin skin) {
        this(config, skin, false);
    }

    /**
     * Subclass constructor: pass {@code deferFormLoad = true} when {@link #createForm} depends on
     * subclass fields, then invoke {@link #loadForms(HeroSkin)} at the end of the subclass constructor.
     */
    protected ProteanAbility(ConfigurationSection config, HeroSkin skin, boolean deferFormLoad) {
        super(config, skin);
        this.selectMode = parseEnum(SelectMode.class, Configs.requireString(this.config, "select"), "select");
        this.cooldownMode = parseEnum(CooldownMode.class,
                Configs.orTemplateString(this.config, "cooldown_mode", "protean.cooldown_mode"), "cooldown_mode");
        this.resetOnRespawn = Configs.orTemplateBoolean(this.config, "reset_on_respawn", "protean.reset_on_respawn");
        this.swapTicks = Configs.orTemplateInt(this.config, "swap_ticks", "protean.swap_ticks");
        if (this.swapTicks < 0) {
            throw new IllegalStateException("ProteanAbility '" + getName() + "' swap_ticks must be >= 0, got " + swapTicks);
        }

        this.followSlot = selectMode == SelectMode.FOLLOW ? Configs.requireString(this.config, "follow") : null;
        this.groundProximity = selectMode == SelectMode.GROUNDED ? Configs.requireDouble(this.config, "ground_proximity") : 0;
        this.sneakForcesAir = selectMode == SelectMode.GROUNDED && this.config.getBoolean("sneak_forces_air", false);
        // Opt-in like sneak_forces_air: nobody can look up further than 90 degrees.
        this.lookUpForcesAirDeg = selectMode == SelectMode.GROUNDED && this.config.contains("look_up_forces_air_deg")
                ? Configs.requireDouble(this.config, "look_up_forces_air_deg") : Double.POSITIVE_INFINITY;
        this.upPitchMax = selectMode == SelectMode.AIM_PITCH ? Configs.requireDouble(this.config, "up_pitch_max") : 0;
        this.downPitchMin = selectMode == SelectMode.AIM_PITCH ? Configs.requireDouble(this.config, "down_pitch_min") : 0;
        this.configuredDefaultForm = this.config.contains("default_form")
                ? Configs.requireString(this.config, "default_form") : null;
        this.configuredBotForm = this.config.contains("bot.form")
                ? Configs.requireString(this.config, "bot.form") : null;

        if (!deferFormLoad) {
            loadForms(skin);
        }
    }

    protected final void loadForms(HeroSkin skin) {
        if (formsLoaded) return;
        formsLoaded = true;

        ConfigurationSection formsSection = Configs.requireSection(this.config, "forms");
        Set<String> rawKeys = formsSection.getKeys(false);
        validateFormKeys(rawKeys);

        for (String key : rawKeys) {
            ConfigurationSection formSec = Configs.requireSection(formsSection, key);
            BaseAbility form = addChild(createForm(key, formSec, skin));
            forms.put(key, form);
            formKeys.add(key);

            if (formSec.contains("held_texture")) {
                heldTextures.put(key, Configs.requireString(formSec, "held_texture"));
            }
            if (selectMode == SelectMode.FOLLOW) {
                String targetForm = Configs.requireString(formSec, "follows");
                if (followMapping.put(targetForm, key) != null) {
                    throw new IllegalStateException("ProteanAbility '" + getName()
                            + "' has duplicate follower for target form '" + targetForm + "'");
                }
            }
        }

        if (configuredDefaultForm != null) {
            int idx = formKeys.indexOf(configuredDefaultForm);
            if (idx < 0) {
                throw new IllegalStateException("ProteanAbility '" + getName()
                        + "' default_form '" + configuredDefaultForm + "' not found in forms: " + formKeys);
            }
            this.defaultFormIndex = idx;
        }
        if (configuredBotForm != null && !forms.containsKey(configuredBotForm)) {
            throw new IllegalStateException("ProteanAbility '" + getName()
                    + "' bot.form '" + configuredBotForm + "' not found in forms: " + formKeys);
        }
        this.selectedIndex = this.defaultFormIndex;
    }

    private void validateFormKeys(Set<String> keys) {
        switch (selectMode) {
            case SELECTED -> {
                if (keys.size() < 2) {
                    throw new IllegalStateException("ProteanAbility '" + getName()
                            + "' (SELECTED) requires at least 2 forms, got " + keys.size());
                }
            }
            case FOLLOW -> {
                if (keys.isEmpty()) {
                    throw new IllegalStateException("ProteanAbility '" + getName()
                            + "' (FOLLOW) requires at least 1 form");
                }
            }
            case GROUNDED -> requireExactKeys(keys, GROUNDED_KEYS);
            case AIM_PITCH -> requireExactKeys(keys, AIM_PITCH_KEYS);
            case SNEAKING -> requireExactKeys(keys, SNEAKING_KEYS);
        }
    }

    private void requireExactKeys(Set<String> actual, Set<String> expected) {
        if (!actual.equals(expected)) {
            throw new IllegalStateException("ProteanAbility '" + getName() + "' (" + selectMode
                    + ") requires exact form keys " + expected + ", got " + actual);
        }
    }

    /** Overridable form factory; defaults to {@link HeroBuilder#buildForm} using the form's {@code type:}. */
    protected BaseAbility createForm(String key, ConfigurationSection section, HeroSkin skin) {
        return HeroBuilder.buildForm(section, skin, getType(), getName());
    }

    @Override
    public void initialize(Hero hero) {
        super.initialize(hero);
        if (selectMode == SelectMode.FOLLOW) {
            Ability target = resolveSlot(hero, followSlot);
            if (!(target instanceof ProteanAbility protean)) {
                throw new IllegalStateException("ProteanAbility '" + getName() + "' follow target '"
                        + followSlot + "' must be a ProteanAbility");
            }
            // Validate 1-to-1 coverage against the target slot's forms.
            for (String targetKey : followMapping.keySet()) {
                if (!protean.hasForm(targetKey)) {
                    throw new IllegalStateException("ProteanAbility '" + getName()
                            + "' declares follows '" + targetKey + "' which does not exist on target '"
                            + followSlot + "' (" + protean.formKeys() + ")");
                }
            }
            for (String targetKey : protean.formKeys()) {
                if (!followMapping.containsKey(targetKey)) {
                    throw new IllegalStateException("ProteanAbility '" + getName()
                            + "' is missing a follower form for target '" + followSlot + "' form '" + targetKey + "'");
                }
            }
            this.followTarget = protean;
            protean.onSwap(h -> refreshDiscreteHotbar(h));
        }
    }

    public SelectMode getSelectMode() { return selectMode; }
    public boolean hasForm(String key) { return forms.containsKey(key); }
    public List<String> formKeys() { return List.copyOf(formKeys); }
    protected BaseAbility form(String key) { return forms.get(key); }

    /** The first form of {@code type}, whichever key it sits under. */
    public <T extends BaseAbility> Optional<T> findForm(Class<T> type) {
        return forms.values().stream().filter(type::isInstance).map(type::cast).findFirst();
    }

    public String currentFormKey(@Nullable Hero hero) {
        return switch (selectMode) {
            case SELECTED -> {
                if (configuredBotForm != null && hero != null
                        && hero.getController() != null && !hero.getController().isPlayer()) {
                    yield configuredBotForm;
                }
                yield formKeys.get(selectedIndex);
            }
            case FOLLOW -> {
                if (followTarget == null) {
                    throw new IllegalStateException("ProteanAbility '" + getName() + "' was not initialized with follow target");
                }
                String targetKey = followTarget.currentFormKey(hero);
                String mapped = followMapping.get(targetKey);
                if (mapped == null) {
                    throw new IllegalStateException("ProteanAbility '" + getName()
                            + "' has no follower form for '" + targetKey + "'");
                }
                yield mapped;
            }
            case GROUNDED -> {
                if (asksForAir(hero)) yield "air";
                yield isNearGround(hero) ? "ground" : "air";
            }
            case AIM_PITCH -> {
                float pitch = hero.getController().getLocation().getPitch();
                if (pitch < upPitchMax) yield "up";
                if (pitch > downPitchMin) yield "down";
                yield "neutral";
            }
            case SNEAKING -> hero.getController().isSneaking() ? "sneaking" : "standing";
        };
    }

    /** {@code select: GROUNDED}: he sneaks or looks far enough up to get the {@code air} form wherever he is. */
    public boolean asksForAir(Hero hero) {
        return sneakForcesAir && hero.getController().isSneaking()
                || -hero.getController().getLocation().getPitch() > lookUpForcesAirDeg;
    }

    public BaseAbility activeForm(@Nullable Hero hero) {
        return forms.get(currentFormKey(hero));
    }

    private boolean isNearGround(Hero hero) {
        Location feet = hero.getController().getLocation();
        RayTraceResult hit = WallDetection.rayTraceBlock(feet.clone().add(0, 0.1, 0), new Vector(0, -1, 0),
                groundProximity + 0.1);
        return hit != null && hit.getHitBlock() != null && hit.getHitBlock().getType() != Material.BARRIER;
    }

    public boolean isDiscrete() {
        return selectMode == SelectMode.SELECTED || selectMode == SelectMode.FOLLOW;
    }

    public boolean isSwapping() {
        return swapTicks > 0 && cooldown.isInUse();
    }

    /**
     * Checked by {@link FormSwap} before it cycles this slot. Return false to refuse the swap
     * outright (no swap sound, message, swap cooldown, or ability use), e.g. while one of the
     * hero's forms is mid-ult.
     */
    protected boolean canSwapForm(Hero hero) {
        return true;
    }

    /** Cycles the selected form by {@code delta} (+1 forward, -1 backward). Only valid for {@code SELECTED}. */
    public BaseAbility cycleForm(Hero hero, int delta) {
        if (selectMode != SelectMode.SELECTED) {
            throw new IllegalStateException("Cannot cycle forms on non-SELECTED ProteanAbility '" + getName() + "'");
        }
        int size = formKeys.size();
        int nextIndex = ((selectedIndex + delta) % size + size) % size;
        return selectFormIndex(hero, nextIndex);
    }

    protected BaseAbility selectFormIndex(Hero hero, int nextIndex) {
        BaseAbility previous = forms.get(formKeys.get(selectedIndex));
        if (nextIndex != selectedIndex) {
            previous.onFormDeselected(hero);
        }
        selectedIndex = nextIndex;
        BaseAbility next = forms.get(formKeys.get(selectedIndex));
        if (swapTicks > 0) {
            cooldown.start(swapTicks * Heroes.MS_PER_TICK);
        }
        onFormSwapped(hero, previous, next);
        refreshDiscreteHotbar(hero);
        syncHeldTexture(hero);
        for (Consumer<Hero> listener : swapListeners) {
            listener.accept(hero);
        }
        return next;
    }

    /** Hook for subclasses reacting to a mode swap (e.g. cancelling a channel, swap-reloading clips). */
    protected void onFormSwapped(Hero hero, BaseAbility previous, BaseAbility next) {}

    public void onSwap(Consumer<Hero> listener) {
        swapListeners.add(listener);
    }

    protected void refreshDiscreteHotbar(Hero hero) {
        if (!isDiscrete()) return;
        CosmeticManager.updateAbilityItemName(hero, getType(), getHotbarName(hero));
    }

    protected String heldTextureForCurrentForm(Hero hero) {
        String key = currentFormKey(hero);
        return heldTextures.getOrDefault(key, CosmeticManager.defaultHeldTexture(hero));
    }

    protected void syncHeldTexture(Hero hero) {
        if (getType() != AbilityType.PRIMARY || !isDiscrete()) return;
        if (heldTextures.isEmpty()) return;
        CosmeticManager.setHeldModel(hero, heldTextureForCurrentForm(hero));
    }

    @Override
    public String getHotbarName(Hero hero) {
        if (isDiscrete()) {
            return activeForm(hero).getName();
        }
        return getName();
    }

    @Override
    public void onCosmeticsApplied(Controller controller) {
        Hero hero = HeroManager.getHero(controller.getUniqueId());
        if (hero != null) {
            syncHeldTexture(hero);
        }
    }

    @Override
    protected boolean canRecast(Hero hero) {
        for (BaseAbility form : forms.values()) {
            if (form.canRecast(hero)) return true;
        }
        return false;
    }

    @Override
    protected boolean tryRecast(Hero hero) {
        for (BaseAbility form : forms.values()) {
            if (form.canRecast(hero)) return form.tryRecast(hero);
        }
        return false;
    }

    @Override
    protected boolean canUse(Hero hero) {
        if (isSwapping()) return false;
        BaseAbility active = activeForm(hero);
        if (cooldownMode == CooldownMode.SHARED) {
            for (BaseAbility form : forms.values()) {
                Cooldown cd = form.getCooldownObject();
                if (cd.isInUse() || cd.getTimeRemaining() > 0) {
                    if (getType() != AbilityType.PRIMARY) {
                        cd.sendNotReadyVisuals(hero, active.getName());
                    }
                    return false;
                }
            }
        }
        int combinedEnergy = getEnergyCost() + active.getEnergyCost();
        if (combinedEnergy > 0 && (int) hero.getEnergy().getCurrentEnergy() < combinedEnergy) {
            if (getType() != AbilityType.PRIMARY) {
                cooldown.sendNotReadyVisuals(hero, active.getName());
            }
            return false;
        }
        return active.canExecute(hero);
    }

    /**
     * Opt-in hook for slots whose forms run a windup and an active phase (Redpool's ult). When
     * true, a cast keeps this slot's own cooldown in its active window for the cast form's
     * {@code windup} + {@code active_duration}, and the cooldown starts once that form is neither
     * winding up nor active: on time, cut short, or on death. Off by default, so every other
     * protean slot starts its cooldown at cast. A subclass that opts in and overrides
     * {@link #onCompositeTick} must call super.
     */
    protected boolean holdsCooldownThroughForm() {
        return false;
    }

    @Override
    protected void onCast(Hero hero) {
        cooldownHeldBy = holdsCooldownThroughForm() ? activeForm(hero) : null;
    }

    @Override
    protected long activeDurationFor(Hero hero) {
        if (cooldownHeldBy == null) return super.activeDurationFor(hero);
        return cooldownHeldBy.windupMs(hero) + cooldownHeldBy.activeDurationFor(hero);
    }

    @Override
    protected void onCompositeTick(Hero hero) {
        if (cooldownHeldBy == null || isWindingUp() || cooldownHeldBy.getCooldownObject().isInUse()) return;
        cooldownHeldBy = null;
        if (cooldown.isInUse()) cooldown.reset();
    }

    @Override
    public void perform(Hero hero) {
        activeForm(hero).execute(hero);
    }

    @Override
    public Cooldown getDisplayCooldown(Hero hero) {
        if (isSwapping()) return cooldown;
        int energy = (int) hero.getEnergy().getCurrentEnergy();

        if (cooldownMode == CooldownMode.SHARED) {
            Cooldown longest = cooldown;
            long bestMs = longest.isInUse() ? longest.getActiveTimeRemaining() : longest.getTimeRemaining();
            for (BaseAbility form : forms.values()) {
                Cooldown fc = form.getDisplayCooldown(hero);
                long ms = fc.isInUse() ? fc.getActiveTimeRemaining() : fc.getTimeRemaining();
                if (ms > bestMs) {
                    bestMs = ms;
                    longest = fc;
                }
            }
            if (bestMs > 0) return longest;
            Cooldown active = activeForm(hero).getDisplayCooldown(hero);
            return !active.isReady(energy) ? active : cooldown;
        }

        Cooldown formCd = activeForm(hero).getDisplayCooldown(hero);
        if (!cooldown.isReady(energy) && formCd.isReady(energy)) return cooldown;
        if (!formCd.isReady(energy) && cooldown.isReady(energy)) return formCd;
        long rootMs = cooldown.isInUse() ? cooldown.getActiveTimeRemaining() : cooldown.getTimeRemaining();
        long formMs = formCd.isInUse() ? formCd.getActiveTimeRemaining() : formCd.getTimeRemaining();
        return formMs > rootMs ? formCd : cooldown;
    }

    @Override
    public Ammo getAmmo() {
        if (selectMode == SelectMode.SELECTED) {
            Ammo formAmmo = forms.get(formKeys.get(selectedIndex)).getAmmo();
            if (formAmmo != null) return formAmmo;
        } else if (selectMode == SelectMode.FOLLOW && followTarget != null) {
            Ammo formAmmo = activeForm(null).getAmmo();
            if (formAmmo != null) return formAmmo;
        }
        return super.getAmmo();
    }

    @Override
    public boolean piercesWalls() {
        if (selectMode == SelectMode.SELECTED) {
            return forms.get(formKeys.get(selectedIndex)).piercesWalls();
        }
        if (selectMode == SelectMode.FOLLOW && followTarget != null) {
            return activeForm(null).piercesWalls();
        }
        return super.piercesWalls();
    }

    @Override
    public void addCooldownMultiplier(Object key, double mult) {
        super.addCooldownMultiplier(key, mult);
        for (BaseAbility form : forms.values()) form.addCooldownMultiplier(key, mult);
    }

    @Override
    public void addCooldownFlat(Object key, double deltaMs) {
        super.addCooldownFlat(key, deltaMs);
        for (BaseAbility form : forms.values()) form.addCooldownFlat(key, deltaMs);
    }

    @Override
    public void removeCooldownModifier(Object key) {
        super.removeCooldownModifier(key);
        for (BaseAbility form : forms.values()) form.removeCooldownModifier(key);
    }

    @Override
    protected void onCompositeDeath(Hero hero) {
        if (resetOnRespawn && selectMode == SelectMode.SELECTED && selectedIndex != defaultFormIndex) {
            selectedIndex = defaultFormIndex;
            for (Consumer<Hero> listener : swapListeners) {
                listener.accept(hero);
            }
        }
    }

    public static Ability resolveSlot(Hero hero, String slotName) {
        return switch (slotName.trim().toLowerCase(Locale.ROOT)) {
            case "primary" -> hero.getPrimaryAbility();
            case "secondary" -> hero.getSecondaryAbility();
            case "smash" -> hero.getSmashAbility();
            default -> throw new IllegalStateException("Unknown ability slot '" + slotName
                    + "' (expected primary, secondary, or smash)");
        };
    }

    private static <E extends Enum<E>> E parseEnum(Class<E> enumType, String raw, String field) {
        try {
            return Enum.valueOf(enumType, raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("Invalid " + field + " '" + raw + "' for " + enumType.getSimpleName());
        }
    }
}
