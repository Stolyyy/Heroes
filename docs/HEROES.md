# Adding a Hero

This guide walks through every file and convention involved in adding a playable hero to Heroes. Start from [src/main/resources/example-hero.yml](../src/main/resources/example-hero.yml) as your template.

---

## 1. Naming Conventions (Three Forms)

A hero has three related identifiers — keep them consistent:

1. **Hero ID (filename):** `src/main/resources/heroes/<id>.yml` (lowercase, no spaces, e.g. `voidcrawler`, `karakot`, `cakemonster`). Used by `HeroConfig`, `/hero <id>`, and `PlayerStats`.
2. **Display name (`name:` in YML):** Player-facing name (e.g. `Void Crawler`, `CakeMonster`).
3. **Asset key (`HeroConfig.assetKey`):** `name:` lowercased with spaces stripped (e.g. `voidcrawler`, `cakemonster`). Used as the `<hero>` prefix in resource-pack ([Heroes4Pack](https://github.com/Stolyyy/Heroes4Pack)) model keys (`<hero>_<texture>_<skin>`). Make sure every `model.hero` field inside the hero YML matches this asset key.

> **Important:** Ability `name:` fields are used as keys in `PlayerStats` (`abilities.<name>`). Do not rename an ability's display `name:` after players have recorded stats with it, or their per-ability history will be orphaned.

---

## 2. Create the Kit Classes (Only When Needed)

Many abilities need **no custom Java at all** — use the built-in generic template keys directly in your hero YML:

| `type:` key | Template class | Use for |
|---|---|---|
| `projectile` | `Projectile` | Standard projectiles, bursts, boomerangs, homing, arcs (`gravity:` plus `launch_lift:`, the upward speed added as a shot is fired), AoE explosions (`aoe:`), optional `visuals.activation_sound`, optional on-hit `status:` |
| `hitscan` | `Hitscan` | Instant ray shots/beams, optional `aoe:`, optional `visuals.activation_sound`, optional on-hit `status:` |
| `dash` | `Dash` | Linear dashes with swept hitboxes and exit velocity, optional on-hit `status:` |
| `cone` | `Cone` | Frustum cone blasts with optional linger, optional on-hit `status:` |
| `shockwave` | `Shockwave` | Radial ground shockwaves with block-wave visuals, or a crater (`visuals.crater`) |
| `buff` | `ActiveAbility` | Timed stat-buff ultimates/actives driven by YAML `modifiers:` (`StatTarget`) and optional `active_skin:` |
| `protean` | `ProteanAbility` | Multi-form slot (`forms:` map) selected by `SELECTED`, `FOLLOW`, `GROUNDED`, `AIM_PITCH`, or `SNEAKING` |
| `formswap` | `FormSwap` | Generic mode-swap ability cycling a `SELECTED` `ProteanAbility` slot (`target:`, optional `reverse_on_sneak:`) |
| `tether` | `Tether` | Minion-leash passive |

Composable utilities in `ability/template/` (owned by custom abilities, not registered as standalone `type:` keys):
- `Aoe` (`aoe:`): spherical detonation with optional `status:`.
- `Hazard` (`hazard:`): timed ground DoT/status area with per-victim hit interval, disc particle redraws, and practice-arena clamping.
- `Meteors` (`meteor:`): telegraphed meteors that land on roofs and stay inside the map.
- `Planted`: world- or entity-attached display tracking.
- `Armable` (`ability/Armable.java`): shared priority-aware weapon-arming contract (`isArmed`, `disarm`, `hasPriority`, `disarmOthers`).

#### Multi-Form (`type: protean`) Rules
- Forms live under `forms:` and always execute through `execute()`, so `cooldown`, `energy_cost`, `ammo`, `windup`, `active_duration`, and `cooldown_starts: RESOLVE` work identically inside a form and at the top level.
- **Root + form costs add up:** if both root and the active form set `energy_cost`, both are checked up front and consumed on cast.
- **Fixed form keys by `select:`:** `GROUNDED` requires `ground`/`air` (+ `ground_proximity:`, optional `sneak_forces_air: true` to always give `air` while sneaking, and `look_up_forces_air_deg:` to give it when looking up further than that); `AIM_PITCH` requires `up`/`neutral`/`down` (+ `up_pitch_max:`, `down_pitch_min:`); `SNEAKING` requires `sneaking`/`standing`; `FOLLOW` requires `follow: primary|secondary|smash` and `follows: <target_form>` on every form; `SELECTED` takes ≥2 custom keys in YML cycle order (+ optional `default_form:`, `bot.form:`, `reset_on_respawn:`, `swap_ticks:`, per-form `held_texture:`).
- **`cooldown_mode:`** `PER_FORM` (default; each form runs its own timer plus optional root lockout floor) or `SHARED` (slot is ready only when every form's timer is ready).
- **Hotbar & stats:** Discrete selectors (`SELECTED`, `FOLLOW`) update the hotbar item's display name to the active form's `name:`; cast-time contextual selectors keep the root `name:`. Stats file under the form's `name:` when set, or inherit the root `name:` when omitted.

When an ability genuinely needs custom mechanics:

1. Create a package `src/main/java/me/stolyy/heroes/ability/kit/<hero>/`.
2. Extend the closest template in `ability/template/` (`BaseAbility`, `ActiveAbility`, `CompositeAbility`, `Hitscan`, `Projectile`, `Cone`, `Dash`, `Shockwave`, `LeapSlam`).
   - Constructor signature must match `(ConfigurationSection config, HeroSkin skin)` and pass both to `super(config, skin)`.
   - Always read config values from `this.config` (not the raw constructor `config` parameter) so per-skin ability overrides apply.
   - Read required values with `Configs.require*` — no silent fallbacks.
   - `ActiveAbility` subclasses automatically apply/remove any YAML `modifiers:` and swap/restore `active_skin:` around `onActivate` / `onDeactivate` — no need to hand-wire stat buffs or temporary skins in Java.
   - Hit templates (`RangedAbility`, `Dash`, `Cone`, and `Aoe`) automatically apply an optional YAML `status:` block on accepted hits through overridable `applyHitStatus(Hero, LivingEntity)` and clean up via `StatusEffects.removeAllFrom(this)` on `onOwnerLost`. Override `applyHitStatus` to attach a callback (e.g. `MarauderGrip`) or opt out (e.g. `PunishgersSecondary.GrenadeProjectile`).
   - If the kit builds its own `Hitbox`, add the practice-arena victim filter and clamp its own ranges (see [docs/DEVELOPMENT.md](DEVELOPMENT.md) §6, "Practice arena").
   - If the ability owns inner template instances, extend `CompositeAbility` (or delegate `tick`, `onDeath`, and `onOwnerLost`) and override `isIndependent()` if detached projectiles/hazards should keep resolving while the hero is eliminated.
3. Register each custom ability type (lowercase key) in `AbilityRegistry.registerAll()`:
   - Add the kit package import at the top of `AbilityRegistry.java`.
   - Call `HeroBuilder.registerAbility("<type>", MyAbility::new);` for each custom ability.
   - If the hero uses a custom `DoubleJump` subclass, register it with `HeroBuilder.registerMobility("<key>", MyMobility::new);` and set `mobility.type: <key>` in the YML.

---

## 3. Create the Hero YML

Copy `src/main/resources/example-hero.yml` to `src/main/resources/heroes/<id>.yml`:

- `heroes/default.yml` supplies hero-level defaults (`stats`, `mobility`, `combat`, `energy`, `unlock`, death/kill sounds). Only override what differs.
- `abilities.primary`, `abilities.secondary`, `abilities.smash`: each requires `type:` matching a key in `AbilityRegistry`.
- `abilities.passives`: YAML list; each entry needs `type:` and `activation:` (`TICK`, `SNEAK`, `DROP`, or `SWAP`).
- `shared.<name>:` (optional, at the root of the hero file): values several of this hero's abilities have in common. An ability section, or a section nested in one, with `shared_block: <name>` reads them as its own, so one edit (`/balance <hero> shared.<name>.<key> <value>`) changes every ability that uses the block. A key set both in the block and on the ability is a `SEVERE` at hero load. `heroes/sato.yml` is the worked example.
- `lore_values:` (optional, on any of the three slots or a passive entry): which of that ability's own values the hero info menu lists under its description, in order. Pick the few that matter for that ability; there is no default list. Each entry is a key path relative to the ability (`damage`, `shockwave.radius`) or `{key: <path>, label: "<text>"}` to name it. Without an inline label the label is `messages.yml` `gui.hero-info.lore-values.labels.<last path segment>`. A top-level key the ability does not set shows its `templates.yml` `ability.<key>` default; a nested path must be set in the hero file. `cooldown`, `active_duration`, `windup` and `miss_cooldown` show as seconds (`5.0s`), `*_ticks` keys are divided by 20 and `*_ms` keys by 1000 and also show as seconds, booleans show as Yes/No, and everything else as written. A missing label, a path that resolves to nothing, or a path to a section is a `SEVERE` at hero load naming hero, slot and entry, and that slot then shows no values. `heroes/bulk.yml` is the worked example:
  ```yaml
  abilities:
    primary:
      lore_values: [damage, knockback, {key: aoe.radius, label: "Blast radius"}, cooldown]
  ```
- `skins.default` and `skins.masterskin`: armor pieces (`chest`, `legs`, `boots`) as leather RGB dyes (`R,G,B`) or sections with optional `material:`, `color:`, `equipment:` (custom worn-armor texture asset key in the resource pack), and `model: true` (sets item `custom_model_data` to `<asset>_<chest|legs|boots>_<skin>`), plus optional `hand:` or `piece_visuals:` overrides.
- `unlock:`: `default-unlocked`, `token-cost`, and `smash-level-requirement`.
- `admin-only: true`: optional flag that hides work-in-progress heroes from non-ops in `/hero` and `HeroSelectGUI`.
- `bot:`, `ai:`, `movement:`, `strategy:`: per-hero bot config (see [docs/BOTS.md](BOTS.md)). If the hero cannot be played by bots yet (e.g. player-packet bow mechanics), add `<id>` to `disabled_heroes:` in `src/main/resources/bots.yml`. Bots never roll `admin-only` or `disabled_heroes` heroes (`BotConfig.eligibleHeroes()`).

> **Reminder:** `Heroes.extractHeroResources()` calls `saveResource(path, false)` on startup, so an existing test server's `plugins/Heroes/heroes/<id>.yml` is never overwritten automatically. When editing an existing hero's YML, either edit the live file directly (or `/balance`) or delete the live copy before restarting.

---

## 4. Status Effects

Abilities that crowd-control or restrict targets declare a status block (typically `status:`, or a custom key such as `victim_status:` / `self_status:`) and load it with `StatusEffects.Spec.fromConfig(config)` (requires `duration:` in seconds) or `StatusEffects.Spec.fromConfigIndefinite(config, key)` (for effects removed explicitly by the ability; rejects `duration:`).

### Three-Layer Resolution

Every toggle and feedback key resolves in three layers — highest wins:

1. **Ability block** (e.g. `abilities.secondary.status.*` in `heroes/<hero>.yml`)
2. **Named preset** (`templates.yml` `status.presets.<preset>.*`, if `preset:` is set)
3. **Defaults** (`templates.yml` `status.defaults.*` — all six toggles `false`, multipliers `1.0`, `hit_reduction_ms: 0`, `hold_break_distance`, `loop_interval_ticks: 10`, default `apply_sound`)

- `preset:` is optional. `id:` names the effect — it selects the action bar label (`messages.yml` `status.indicator.<id>`) and is matched by `hero.status().has(id)`.
- `id:` defaults to the `preset:` name. A block with neither `preset:` nor `id:`, an unknown `preset:`, or an `id:` without a `messages.yml` `status.indicator.<id>` entry fails loudly during `HeroBuilder.validateAll()`.
- Never hardcode preset ids or toggle combinations in Java.
- Kit-side rules (apply after the ability's own `execute()`, remove with `StatusEffects.removeAllFrom(this)` in `onDeath` / `onOwnerLost`, no private stun flags) are in [docs/DEVELOPMENT.md](DEVELOPMENT.md) §6, "Status effects".

### Toggles (`true` enables the restriction / behaviour)

- `block_move` — prevents walking and ground-jumping; victim still falls and takes knockback. Walking is stopped with a walk lock in `Attributes` that leaves the victim's field of view unchanged.
- `block_jump` — blocks double jumps (including hero-specific mobility variants).
- `block_abilities` — blocks primary, secondary, smash, and passive inputs (an active primary or secondary override still fires).
- `block_jab` — blocks left-click jabs.
- `hold` — pins the victim in place (zero gravity, ignores knockback, small drift pulled back by velocity, never by a teleport, so the victim's view is never moved); implies `block_move` and `block_jump`. A victim found more than `hold_break_distance` blocks (default `status.defaults.hold_break_distance`) from the hold's spot, which only a teleport does in one tick, loses every `hold` effect on them. The spot follows the victim for the first few ticks so a client still carrying its pre-hold momentum is not pulled back or freed.
- `break_on_knockback` — ends the effect early when the victim takes knockback.
- `break_knockback_min` (blocks per tick, default `0.0`) — with `break_on_knockback`, a hit that would launch the victim slower than this does not end the effect. Combined with `hold`, weak hits deal damage without moving the victim and only a hard one knocks them loose.
- `break_knockback_adds_up` (default `false`) — with `break_knockback_min`, the knockback of every hit taken during the effect is added up, so several weak hits end it too.

### Modifiers & Hit Reduction

- `speed_multiplier` (`>= 0`, default `1.0`) — multiplies victim movement speed via `Attributes` (hero victims only; stacks multiplicatively across effects).
- `gravity_multiplier` (`>= 0`, default `1.0`) — multiplies victim gravity via `Attributes` (hero victims only; stacks multiplicatively).
- `knockback_taken_multiplier` (`>= 0`, default `1.0`) — multiplies knockback taken via `Attributes` (hero victims only; stacks multiplicatively).
- `hit_reduction_ms` (`>= 0`, default `0`) — milliseconds subtracted from remaining time on each damaging (`> 0`) `Interactions` hit after the tick the effect was applied (timed effects only; ends via normal expiry on the next tick).

### Feedback Keys

All sound and visual blocks use the same `SoundEffect` / `VisualEffect` formats as ability `visuals:` (so `templates.yml` `sound:` and `visual:` defaults apply inside them). Visuals play at the victim's location; sounds play through `SoundEffect.play(location, controller)` so each block's `scope` controls who hears it. Feedback and action bar labels are skipped when an ability applies a status to its own caster, and practice dummies receive sounds and visuals too.

- `apply_sound` (always resolves via `status.defaults`) / `apply_visual` (optional) — played once when the effect starts; not replayed when the same source refreshes it.
- `end_sound` / `end_visual` (optional) — played when the effect ends by expiry, knockback break, or explicit source removal; skipped when cleared by death, respawn, elimination, or cleanup.
- `loop_sound` / `loop_visual` (optional) and `loop_interval_ticks` — played every `loop_interval_ticks` ticks while active.

---

## 5. Optional Wiring

- **Chat aliases:** Add shortcuts in `HeroConfig.HERO_ALIASES` if desired (must resolve to the lowercase hero ID filename).
- **Lobby NPC:** Add an entry under `heroes:` in `src/main/resources/lobby.yml` if you want a physical lobby display NPC for the hero (`HeroSelectGUI` lists all heroes dynamically without this).
- **Resource pack models & sounds:**
  - Models use string-keyed custom model data in the resource pack repository ([Heroes4Pack](https://github.com/Stolyyy/Heroes4Pack)), under `assets/minecraft/items/`: `sponge.json` (`<asset>_head_<skin>`), `stick.json` (`<asset>_item_<skin>`), and `stone.json` (`<asset>_<texture>_default`). Missing keys safely fall back to the base vanilla item during development.
  - Document new keys in the pack repo's [MODELS.md](https://github.com/Stolyyy/Heroes4Pack/blob/main/MODELS.md).
  - `hurt_sound.sound` (and default `<asset>.pain`) can point to a custom pack sound (an event in the pack's `assets/minecraft/sounds.json`) or a vanilla Minecraft sound event.

---

## 6. Verify

1. Run `./gradlew compileJava` (or `.\gradlew.bat compileJava` on Windows).
2. Boot a test server — `HeroBuilder.validateAll()` builds every hero at enable time and logs any missing/unregistered keys immediately.
3. Run `/hero <id>` then `/practice` to test every ability against knockback dummies, and test a custom game with bots.
4. Use `/balance <id> <path> <value>` and `/balance reload` to tune numbers live, then mirror finalized numbers back into `src/main/resources/heroes/<id>.yml`.
