# AGENTS.md

Guidance for anyone (human or agent) changing ChestsPlusPlus. The aim is code that reads well at a glance: short methods, few
comments, no repeated logic.

## Build and test

- `./gradlew spotlessApply` formats the code. Run it before committing: CI runs `./gradlew build`, which fails on unformatted code.
- `./gradlew unitTest integrationTest` runs the JVM tests. See [docs/testing.md](docs/testing.md) for E2E and the manual checklist.
- `./gradlew v2UpgradeFixture` builds a v2 world for testing the upgrade, `runV2Upgrade` runs it on v3 and `resetV2Upgrade`
  restores it. See [docs/testing.md](docs/testing.md#v2-upgrade).
- `./gradlew benchmarkWorlds` then `./gradlew benchmark` measure v3's server cost against v2's. See [docs/benchmarking.md](docs/benchmarking.md).
- The build's server tasks live in `buildSrc` as convention plugins (`chestsplusplus.e2e`, `.v2-upgrade`, `.benchmark`, `.dev-server`);
  `build.gradle.kts` only configures the plugin itself.
- The compiler runs with `-Xlint:all -Werror`, so any warning fails the build. That includes Error Prone and NullAway (JSpecify
  mode, main code only). Paper calls NullAway misreads go through `PaperApi`.
- Declare every new permission node, with its description and default, in `build.gradle.kts`'s `permissions { }` block. Paper makes
  an undeclared node op-only; `PermissionsTest` fails on a node that is used but not declared, or declared but not used.
- `ArchitectureTest` (part of `unitTest`) checks the package, `Components`, logging and SQL rules below. `lombok.config` rejects the
  banned Lombok annotations.
- `unitTest` and `integrationTest` write JaCoCo reports to `build/reports/jacoco/<task>/html`; `jacocoMergedReport` runs both and
  combines them.
- `./gradlew runServer` runs on the JetBrains Runtime with a hot-swap agent. While it runs, `./gradlew classes` (or `-t classes`,
  or an IntelliJ build) swaps changed classes into the live server, including added methods, fields and classes. New static
  fields get their initialisers run, but new instance fields stay null on objects that already exist. Restart for
  anything that only runs in `onEnable` (new listeners, commands, tickers) and for resource changes. On Windows, the server locks
  the plugin jar, so don't run `build` or `shadowJar` while it's up.

## Formatting

- The Eclipse formatter ([config/eclipse-formatter.xml](config/eclipse-formatter.xml)) wraps at 150 columns and keeps line breaks
  you write yourself.
- Keep ordinary calls on one line up to 150 columns. Don't put one argument per line.
- Write builder chains one call per line: Brigadier trees, dialog builders, HTTP requests, longer streams.
- Put field annotations on the field's line: `@Getter private final NodeIndex nodes = new NodeIndex();`.

## Comments

- Comment the *why*, not the *what*. If a comment restates the code, delete it.
- Keep comments that record a non-obvious constraint: Paper or MockBukkit quirks, thread rules, hot paths, why a check runs last.
- Prefer a one-line Javadoc. Skip Javadoc where the name already says it all.
- Don't add section-divider comments (`// ---- Helpers ----`), references to design-doc sections or spikes, or notes about how v2
  did things.

## Methods and classes

- If a method needs comments to separate its parts, split it into named methods. `ChestsPlusPlus.onEnable` is the model: one call
  per lifecycle step.
- Guard checks return a `@Nullable Refusal` (its message and placeholders) and never send. Send the first one once:
  `if (checks.refused(player, checks.enabled(type), checks.manage(player, group))) return;`, as in `GroupActions`. Checks that
  are expensive or fire events go in a helper that returns early, as in `LinkService.linkRefusal`.
- Use modern Java: pattern-matching `switch` over sealed types, `_` for unused pattern variables, records for data, streams for small
  collection queries, early returns.
- Use imports, not fully qualified names. The one exception is Paper's `io.papermc.paper.command.brigadier.Commands`, which clashes
  with our own `Commands` class.
- Name string keys that are defined in one place and read in another, like dialog input keys (`GroupScreen.NAME_INPUT`).
- Don't take nullable callbacks. Accept a `Runnable` and have callers pass `() -> {}`.
- When a class starts doing several jobs, move the extra jobs out (as was done with `PlayerNames`, `DoubleChests` and
  `AccessService.accessibleGroups`).

## Dependencies

- Pass collaborators in through the constructor. `ChestsPlusPlus.onEnable` builds them in steps that each return a record
  (`Features`, `Storage`, `Migration`), which it bundles into `Components`. Only the root package and the command classes see those
  records: commands are built at bootstrap, before enable, so they read `components.features()` when a command runs.
- Every user-facing action goes through `GroupActions`, so a dialog button can never do more than the equivalent command.
- Keep packages acyclic: `chestlink` and `autocraft` depend on `link`, never the other way round.

## Lombok

- **Logging:** `@Slf4j(topic = ChestsPlusPlus.NAME)`. That is the same logger as Paper's `getSLF4JLogger()`, so console output keeps
  the plugin's name. Don't inject `Logger`s or call `getSLF4JLogger()`.
- **Constructors:** `@RequiredArgsConstructor` when a constructor only assigns fields. The generated parameters follow field
  declaration order, so check that callers' argument order still matches. Two fields of the same type swapped silently is the risk.
- **Getters:** `@Getter` on the field for a trivial accessor. `lombok.config` sets fluent accessors, so you get `group()`, not
  `getGroup()`.
- **Setters:** write them by hand. Fluent setters would turn `setPublic(boolean)` into `isPublic(boolean)`.
- **Don't use:** `@UtilityClass`, `@Data`, `@Builder`. Records cover data classes.

## Reuse these instead of rewriting them

| Need | Use |
|---|---|
| Choose a value per group type | `type.pick(chestlinkValue, autocraftValue)`, `type.displayName()` |
| A message or permission every group type has | `GroupMessage.X.of(type)`, `Permissions.of(type, GroupPermission.X)` |
| Type-specific behaviour for a group (open, icon, summary, display, link hooks) | `handlers.of(group)` or `handlers.of(type)`, never null. A new hook is a `protected abstract` method on `GroupTypeHandler<G>`, typed on `G`, behind a `final` bridge |
| Send a message | `services.send(audience, Message.X, ...)` |
| Refuse an action: feature off, permission, blacklisted world, can't use or manage a group | `Checks`: `checks.refused(player, ...)` sends the first refusal, `Checks.first(...)` returns it unsent |
| Common placeholders | `Messages.group(group)`, `Messages.player(name)`, `Messages.text(key, int)` |
| Node or group at a block (no allocation) | `services.nodes().at(block)`, `services.groupAt(block)` |
| Player names | `PlayerNames.of(uuid)`, `PlayerNames.join(uuids)` |
| A slot holds a real item (not null, air or amount 0) | `Items.present(item)`. NullAway knows the item is non-null where it returned true, so test it in the condition itself rather than saving it to a boolean |
| Groups a player can use, with owner names and command references | `services.access().accessibleGroups(...)`, then `ownerName(group)` / `reference(group)`, never `PlayerNames.of(group.owner())` per group |
| Right-click on a linked block | `LinkService.claimNodeClick(event, type)` |
| Ask protection plugins about a block the player didn't click | `ProtectionCheck.passes(player, block, face)`; interact listeners return early while `isFiringSyntheticInteract()` |
| Values by block position, per world, with a chunk's values on demand | `BlockMap<V>`: `get(world, packed)` allocates nothing, plus `inChunk` and `removeChunk` |
| Display entities that are never saved and can be told from other plugins' | `MarkerDisplays.spawn(block, placement, type, viewRange, setup)` and `isOurs(entity)` |
| A dialog screen | build it from `Dialogs` (single-use buttons and links that run on the main thread, `onGroup`, `show`, `multiAction`, icons); open other screens through `Navigator`, never by holding them |
| Repeating work | `Tickers.every` / `Tickers.everyInterval`. Never one task per group or node. |
| Work on the main thread | `services.mainThread().run(task)` (inline when already on it) or `.nextTick(task)` (after the current event). Both drop work once the plugin is disabled |
| Ghost-item inventories | extend `GhostEditor`; `MenuListener` enforces the no-real-items rules |
| Clickable chest menus | `Menu` / `PaginatedMenu` |
| A new custom inventory | its holder implements `CppInventoryHolder`, so disabling the plugin closes it |
| Close an inventory's viewers, or find the players with a kind of inventory open | `Viewers.close(inventory)` (optionally only those a predicate picks), `Viewers.withHolder(HolderType.class)` |
| Save a model change | `services.groups().changed(group)`, which saves and redisplays it. Registry mutators (`rename`, `setPublic`, `addMember`, ...) announce themselves; `trust` and the migration state tell their stores through `listen`. The next flush saves the whole group |
| SQL | a `RecordTable` in the store that owns the table; anything it can't do is a plain JDBI call in that store. Schema: edit `V1.sql` until v3 ships (then clear your dev database), afterwards a new `db/migration/V<n>.sql` with `Database.SCHEMA_VERSION` bumped |
| A new service | build it where its record is built (`Features.create`, `Migration.start`) and add it to that record only if something reads it after enable; pass it on by constructor |
| Persist a new kind of thing | a row record, its `CREATE TABLE`, a `RowStore` for one row per key or a `TrackedStore` for aggregates, `persistence.register(store)` and `model.listen(store::markDirty)` in `ChestsPlusPlus.openDatabase` (`Migration.Models.registerStores` for v2 state), and the model fires its `Listeners` wherever the data changes |
| Command tree pieces | `Commands.literal`, `argument`, `permission`, `playerArgument` |

## Runtime libraries

- Add a library Paper should download at startup (rather than shading it) as `paperLibrary(...)` in `build.gradle.kts`.
  `ChestsPlusPlusLoader` resolves everything in that configuration from Paper's Maven Central mirror.

## Runtime rules

- The model (groups, nodes, trust) is main-thread only. Only `Persistence`'s I/O thread touches the database, apart from loading at
  startup. A store's `snapshot` runs on the main thread and must copy what it needs: clone `ItemStack`s, since `getContents()` returns
  live mirrors and items are serialised on the I/O thread.
- Model listeners run synchronously on the main thread. Loading must not fire them, or startup rewrites the database: a store's
  `load` replaces state silently, and `GroupRegistry.add` is silent, as is anything done to a group before it is added.
- Hot paths can run every tick per hopper. Keep `HopperBridge.onSearch`, `FilterListener.onPrepareTransfer` and
  `FilterListener.onMove` to a few lookups with no allocation for unfiltered hoppers. Only scan source slots for a filtered
  destination. The same lookup budget applies to `GolemBridge.onValidate` and `onValidated` (several times per tick per
  searching golem) and `GolemBridge.onGameEvent` (every game event, footsteps included). Their lookups, `NodeIndex.at` / `get` and
  `FilterIndex.get`, are each a `BlockMap.get`.
