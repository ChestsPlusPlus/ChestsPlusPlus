package com.jamesdpeters.chestsplusplus.filter;

import static org.assertj.core.api.Assertions.assertThat;

import com.jamesdpeters.chestsplusplus.Permissions;
import com.jamesdpeters.chestsplusplus.filter.HopperFilter.Match;
import com.jamesdpeters.chestsplusplus.filter.HopperFilter.Mode;
import com.jamesdpeters.chestsplusplus.link.SyntheticMoveEvent;
import com.jamesdpeters.chestsplusplus.model.ChestLinkGroup;
import com.jamesdpeters.chestsplusplus.model.GroupType;
import com.jamesdpeters.chestsplusplus.testing.PluginTestBase;
import com.jamesdpeters.chestsplusplus.testing.WallSigns;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import net.kyori.adventure.text.Component;
import org.bukkit.ExplosionResult;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.Container;
import org.bukkit.block.Hopper;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.event.Event;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryMoveItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.BrewerInventory;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.FurnaceInventory;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

class FilterIntegrationTest extends PluginTestBase {

    private final ItemGrouping grouping = new ItemGrouping(List.of(Set.of(Material.OAK_LOG, Material.BIRCH_LOG)));
    private World world;
    private FilterService filters;

    @BeforeEach
    void setUp() {
        world = tileWorld("world");
        filters = features().filters();
    }

    private static HopperFilter filter(Material material, Mode mode, Match match) {
        return new HopperFilter(ItemStack.of(material), mode, match);
    }

    private Block hopperAt(int x) {
        Block block = world.getBlockAt(x, 64, 0);
        block.setType(Material.HOPPER);
        return block;
    }

    private Inventory inventoryOf(Block block) {
        return ((Container) block.getState(false)).getInventory();
    }

    @Test
    void semanticsDenyWinsAllowRestrictsEmptyPasses() {
        assertThat(new CompiledFilter(List.of(), grouping).accepts(ItemStack.of(Material.DIRT))).isTrue();

        CompiledFilter allowStone = new CompiledFilter(List.of(filter(Material.STONE, Mode.ALLOW, Match.TYPE)), grouping);
        assertThat(allowStone.accepts(ItemStack.of(Material.STONE, 5))).isTrue();
        assertThat(allowStone.accepts(ItemStack.of(Material.DIRT))).isFalse();

        CompiledFilter both = new CompiledFilter(
                List.of(filter(Material.STONE, Mode.ALLOW, Match.TYPE), filter(Material.STONE, Mode.DENY, Match.TYPE)), grouping);
        assertThat(both.accepts(ItemStack.of(Material.STONE))).isFalse();

        CompiledFilter denyLogs = new CompiledFilter(List.of(filter(Material.OAK_LOG, Mode.DENY, Match.SIMILAR)), grouping);
        assertThat(denyLogs.accepts(ItemStack.of(Material.BIRCH_LOG))).isFalse();
        assertThat(denyLogs.accepts(ItemStack.of(Material.DIRT))).isTrue();
    }

    @Test
    void exactMatchesComponentsTypeDoesNot() {
        ItemStack named = ItemStack.of(Material.DIAMOND);
        named.editMeta(meta -> meta.displayName(Component.text("special")));
        CompiledFilter exact = new CompiledFilter(List.of(new HopperFilter(named, Mode.ALLOW, Match.EXACT)), grouping);
        CompiledFilter type = new CompiledFilter(List.of(new HopperFilter(named, Mode.ALLOW, Match.TYPE)), grouping);

        assertThat(exact.accepts(named.asQuantity(3))).isTrue();
        assertThat(exact.accepts(ItemStack.of(Material.DIAMOND))).isFalse();
        assertThat(type.accepts(ItemStack.of(Material.DIAMOND))).isTrue();
    }

    @Test
    void filtersRoundTripThroughHopperPdcAndIndex() {
        Block hopper = hopperAt(0);
        List<HopperFilter> stored = List.of(filter(Material.STONE, Mode.ALLOW, Match.EXACT), filter(Material.OAK_LOG, Mode.DENY, Match.SIMILAR));

        filters.write(hopper, stored);

        assertThat(filters.read(hopper)).isEqualTo(stored);
        assertThat(filters.index().get(hopper)).isNotNull();
        FilterCodec codec = new FilterCodec(plugin);
        assertThat(codec.read(((Hopper) hopper.getState(false)).getPersistentDataContainer())).isEqualTo(stored);
        // Per side: an Allow row (green pane + stone) and a Deny row (red pane + log); 4 sides; no glow outline.
        assertThat(filters.displays().displayCount()).isEqualTo(16);
        var icons = world.getEntitiesByClass(org.bukkit.entity.ItemDisplay.class);
        assertThat(icons).noneMatch(e -> e.isGlowing());
        assertThat(icons).allMatch(e -> e.getItemDisplayTransform() == org.bukkit.entity.ItemDisplay.ItemDisplayTransform.GUI);
        assertThat(icons).filteredOn(e -> e.getItemStack().getType() == Material.LIME_STAINED_GLASS_PANE).hasSize(4);
        assertThat(icons).filteredOn(e -> e.getItemStack().getType() == Material.RED_STAINED_GLASS_PANE).hasSize(4);

        filters.write(hopper, List.of());
        assertThat(filters.index().get(hopper)).isNull();
        assertThat(filters.displays().displayCount()).isZero();
    }

    @Test
    void chunkUnloadDropsOnlyThatChunksFilters() {
        world.loadChunk(1, 0);
        Block unloading = hopperAt(0);
        Block staying = hopperAt(16);
        filters.write(unloading, List.of(filter(Material.STONE, Mode.ALLOW, Match.TYPE)));
        filters.write(staying, List.of(filter(Material.STONE, Mode.ALLOW, Match.TYPE)));

        filters.chunkUnloaded(world.getChunkAt(0, 0));

        assertThat(filters.index().get(unloading)).isNull();
        assertThat(filters.index().get(staying)).isNotNull();
        assertThat(filters.index().indexedCount()).isEqualTo(1);
        assertThat(filters.displays().displayCount()).isEqualTo(8);
    }

    @Test
    void rejectedItemsAreCancelledAndTheNextAcceptableOneMoves() {
        Block hopper = hopperAt(0);
        filters.write(hopper, List.of(filter(Material.STONE, Mode.ALLOW, Match.TYPE)));
        Block chest = world.getBlockAt(0, 65, 0);
        chest.setType(Material.CHEST);
        Inventory source = inventoryOf(chest);
        source.setItem(0, ItemStack.of(Material.DIRT, 5));
        source.setItem(1, ItemStack.of(Material.STONE, 5));

        Inventory destination = inventoryOf(hopper);
        InventoryMoveItemEvent event = new InventoryMoveItemEvent(source, ItemStack.of(Material.DIRT), destination, false);
        server.getPluginManager().callEvent(event);

        assertThat(event.isCancelled()).isTrue();
        // Stall avoidance moved one stone instead.
        assertThat(destination.contains(Material.STONE, 1)).isTrue();
        assertThat(source.getItem(1).getAmount()).isEqualTo(4);
        assertThat(source.getItem(0).getAmount()).isEqualTo(5);

        InventoryMoveItemEvent accepted = new InventoryMoveItemEvent(source, ItemStack.of(Material.STONE), destination, false);
        server.getPluginManager().callEvent(accepted);
        assertThat(accepted.isCancelled()).isFalse();
    }

    private Inventory chestOfDirtAndStone() {
        Block chest = world.getBlockAt(0, 65, 0);
        chest.setType(Material.CHEST);
        Inventory source = inventoryOf(chest);
        source.setItem(0, ItemStack.of(Material.DIRT, 5));
        source.setItem(1, ItemStack.of(Material.STONE, 5));
        return source;
    }

    private void offerDirt(Inventory source, Block hopper) {
        server.getPluginManager().callEvent(new InventoryMoveItemEvent(source, ItemStack.of(Material.DIRT), inventoryOf(hopper), false));
    }

    @Test
    void stallAvoidanceReportsBothInventoriesItChanged() {
        Block hopper = hopperAt(0);
        filters.write(hopper, List.of(filter(Material.STONE, Mode.ALLOW, Match.TYPE)));
        Inventory source = chestOfDirtAndStone();
        Inventory into = inventoryOf(hopper);
        List<Inventory> changed = new ArrayList<>();
        FilterListener listener = new FilterListener(services(), filters, filters.index(), features().protection(),
                features().chestLinks(), changed::add);

        listener.onMove(new InventoryMoveItemEvent(source, ItemStack.of(Material.DIRT), into, false));

        assertThat(into.contains(Material.STONE, 1)).isTrue();
        assertThat(changed).containsExactly(source, into);
    }

    @Test
    void stallCooldownWorksAcrossTickCounterOverflow() {
        CompiledFilter filter = new CompiledFilter(List.of(), grouping);
        int start = Integer.MAX_VALUE - 3;
        assertThat(filter.manualMoveAllowed(start)).isTrue();
        filter.allowManualMoveAt(start + FilterListener.STALL_COOLDOWN_TICKS);
        assertThat(filter.manualMoveAllowed(start)).isFalse();
        assertThat(filter.manualMoveAllowed(start + FilterListener.STALL_COOLDOWN_TICKS - 1)).isFalse();
        assertThat(filter.manualMoveAllowed(start + FilterListener.STALL_COOLDOWN_TICKS)).isTrue();
    }

    @Test
    void stallAvoidanceMovesOneStackPerHopperCooldown() {
        Block hopper = hopperAt(0);
        filters.write(hopper, List.of(filter(Material.STONE, Mode.ALLOW, Match.TYPE)));
        Inventory source = chestOfDirtAndStone();

        offerDirt(source, hopper);
        offerDirt(source, hopper);
        assertThat(source.getItem(1).getAmount()).isEqualTo(4);

        server.getScheduler().performTicks(FilterListener.STALL_COOLDOWN_TICKS);
        offerDirt(source, hopper);
        assertThat(source.getItem(1).getAmount()).isEqualTo(3);
    }

    @Test
    void explodingAHopperDropsItsIndexEntryAndDisplays() {
        Block hopper = hopperAt(0);
        filters.write(hopper, List.of(filter(Material.STONE, Mode.ALLOW, Match.TYPE)));

        server.getPluginManager()
                .callEvent(new BlockExplodeEvent(hopper, hopper.getState(), new ArrayList<>(List.of(hopper)), 1f, ExplosionResult.DESTROY));

        assertThat(filters.index().get(hopper)).isNull();
        assertThat(filters.displays().displayCount()).isZero();
    }

    @ParameterizedTest
    @EnumSource(value = Material.class, names = {"FURNACE", "BLAST_FURNACE", "SMOKER"})
    void stallAvoidanceLeavesCookingIngredientsAndFuelAlone(Material machine) {
        Block hopper = hopperAt(0);
        filters.write(hopper, List.of(filter(Material.COAL, Mode.ALLOW, Match.TYPE), filter(Material.IRON_ORE, Mode.ALLOW, Match.TYPE)));
        Block sourceBlock = hopper.getRelative(BlockFace.UP);
        sourceBlock.setType(machine);
        FurnaceInventory source = (FurnaceInventory) inventoryOf(sourceBlock);
        source.setSmelting(ItemStack.of(Material.IRON_ORE, 5));
        source.setFuel(ItemStack.of(Material.COAL, 5));
        source.setResult(ItemStack.of(Material.GLASS, 5));

        server.getPluginManager().callEvent(new InventoryMoveItemEvent(source, ItemStack.of(Material.GLASS), inventoryOf(hopper), false));

        assertThat(inventoryOf(hopper).isEmpty()).isTrue();
        assertThat(source.getSmelting()).isEqualTo(ItemStack.of(Material.IRON_ORE, 5));
        assertThat(source.getFuel()).isEqualTo(ItemStack.of(Material.COAL, 5));
    }

    @ParameterizedTest
    @EnumSource(value = Material.class, names = {"BUCKET", "WATER_BUCKET"})
    void stallAvoidanceCanStillDrainFurnaceBuckets(Material bucket) {
        Block hopper = hopperAt(0);
        filters.write(hopper, List.of(filter(bucket, Mode.ALLOW, Match.TYPE)));
        Block sourceBlock = hopper.getRelative(BlockFace.UP);
        sourceBlock.setType(Material.FURNACE);
        FurnaceInventory source = (FurnaceInventory) inventoryOf(sourceBlock);
        source.setFuel(ItemStack.of(bucket));
        source.setResult(ItemStack.of(Material.GLASS, 5));

        server.getPluginManager().callEvent(new InventoryMoveItemEvent(source, ItemStack.of(Material.GLASS), inventoryOf(hopper), false));

        assertThat(inventoryOf(hopper).contains(bucket)).isTrue();
        assertThat(source.getItem(1)).isNull();
    }

    @Test
    void stallAvoidanceLeavesBrewingIngredientsAndFuelAlone() {
        Block hopper = hopperAt(0);
        filters.write(hopper, List.of(filter(Material.NETHER_WART, Mode.ALLOW, Match.TYPE), filter(Material.BLAZE_POWDER, Mode.ALLOW, Match.TYPE)));
        Block sourceBlock = hopper.getRelative(BlockFace.UP);
        sourceBlock.setType(Material.BREWING_STAND);
        BrewerInventory source = (BrewerInventory) inventoryOf(sourceBlock);
        source.setItem(0, ItemStack.of(Material.POTION));
        source.setIngredient(ItemStack.of(Material.NETHER_WART, 5));
        source.setFuel(ItemStack.of(Material.BLAZE_POWDER, 5));

        server.getPluginManager().callEvent(new InventoryMoveItemEvent(source, ItemStack.of(Material.POTION), inventoryOf(hopper), false));

        assertThat(inventoryOf(hopper).isEmpty()).isTrue();
        assertThat(source.getIngredient()).isEqualTo(ItemStack.of(Material.NETHER_WART, 5));
        assertThat(source.getFuel()).isEqualTo(ItemStack.of(Material.BLAZE_POWDER, 5));
    }

    @Test
    void stallAvoidanceCanStillDrainReturnedBrewingBottles() {
        Block hopper = hopperAt(0);
        filters.write(hopper, List.of(filter(Material.GLASS_BOTTLE, Mode.ALLOW, Match.TYPE)));
        Block sourceBlock = hopper.getRelative(BlockFace.UP);
        sourceBlock.setType(Material.BREWING_STAND);
        BrewerInventory source = (BrewerInventory) inventoryOf(sourceBlock);
        source.setItem(0, ItemStack.of(Material.POTION));
        source.setIngredient(ItemStack.of(Material.GLASS_BOTTLE));

        server.getPluginManager().callEvent(new InventoryMoveItemEvent(source, ItemStack.of(Material.POTION), inventoryOf(hopper), false));

        assertThat(inventoryOf(hopper).contains(Material.GLASS_BOTTLE)).isTrue();
        assertThat(source.getItem(3)).isNull();
    }

    /** Another plugin refusing hopper moves of {@code refused}, at {@code priority}. */
    private void refuse(EventPriority priority, Predicate<InventoryMoveItemEvent> refused) {
        server.getPluginManager().registerEvent(InventoryMoveItemEvent.class, new Listener() {}, priority, (listener, event) -> {
            if (event instanceof InventoryMoveItemEvent move && refused.test(move)) move.setCancelled(true);
        }, plugin);
    }

    @Test
    void stallAvoidanceAsksOtherPluginsAboutTheItemItMoves() {
        Block hopper = hopperAt(0);
        filters.write(hopper, List.of(filter(Material.STONE, Mode.ALLOW, Match.TYPE)));
        Block chest = world.getBlockAt(0, 65, 0);
        chest.setType(Material.CHEST);
        Inventory source = inventoryOf(chest);
        source.setItem(0, ItemStack.of(Material.DIRT, 5));
        source.setItem(1, ItemStack.of(Material.STONE, 5));
        refuse(EventPriority.NORMAL, move -> move.getItem().getType() == Material.STONE);

        server.getPluginManager().callEvent(new InventoryMoveItemEvent(source, ItemStack.of(Material.DIRT), inventoryOf(hopper), false));

        assertThat(inventoryOf(hopper).isEmpty()).isTrue();
        assertThat(source.getItem(1).getAmount()).isEqualTo(5);
    }

    @Test
    void stallAvoidanceMovesNothingOutOfAChestLockedByALatePlugin() {
        Block hopper = hopperAt(0);
        filters.write(hopper, List.of(filter(Material.STONE, Mode.ALLOW, Match.TYPE)));
        Block chest = world.getBlockAt(0, 65, 0);
        chest.setType(Material.CHEST);
        Inventory source = inventoryOf(chest);
        source.setItem(0, ItemStack.of(Material.DIRT, 5));
        source.setItem(1, ItemStack.of(Material.STONE, 5));
        refuse(EventPriority.HIGHEST, move -> move.getSource().equals(source));

        server.getPluginManager().callEvent(new InventoryMoveItemEvent(source, ItemStack.of(Material.DIRT), inventoryOf(hopper), false));

        assertThat(inventoryOf(hopper).isEmpty()).isTrue();
        assertThat(source.getItem(1).getAmount()).isEqualTo(5);
    }

    @Test
    void aSyntheticMoveGetsTheFiltersAnswerAndMovesNothing() {
        Block hopper = hopperAt(0);
        filters.write(hopper, List.of(filter(Material.STONE, Mode.ALLOW, Match.TYPE)));
        Inventory source = chestOfDirtAndStone();

        assertThat(SyntheticMoveEvent.allows(source, ItemStack.of(Material.DIRT), inventoryOf(hopper))).isFalse();
        assertThat(SyntheticMoveEvent.allows(source, ItemStack.of(Material.STONE), inventoryOf(hopper))).isTrue();
        assertThat(inventoryOf(hopper).isEmpty()).isTrue();
        assertThat(source.getItem(1).getAmount()).isEqualTo(5);
    }

    @Test
    void stallAvoidanceStillMovesOutOfALinkedChest() {
        Block hopper = hopperAt(3);
        filters.write(hopper, List.of(filter(Material.STONE, Mode.ALLOW, Match.TYPE)));
        Inventory into = inventoryOf(hopper);
        // The relayed lock check asks about the linked chest the hopper pulls from, which is wherever the hopper's inventory says it is.
        Block chest = into.getLocation().getBlock().getRelative(BlockFace.UP);
        chest.setType(Material.CHEST);
        PlayerMock alice = server.addPlayer("Alice");
        WallSigns.write(alice, chest, "[ChestLink]", "mats");
        Inventory group = ((ChestLinkGroup) services().groups().find(GroupType.CHESTLINK, alice.getUniqueId(), "mats")).inventory();
        group.setItem(0, ItemStack.of(Material.DIRT, 5));
        group.setItem(1, ItemStack.of(Material.STONE, 5));

        InventoryMoveItemEvent event = new InventoryMoveItemEvent(group, ItemStack.of(Material.DIRT), into, false);
        server.getPluginManager().callEvent(event);

        assertThat(event.isCancelled()).isTrue();
        assertThat(into.contains(Material.STONE, 1)).isTrue();
        assertThat(group.getItem(1).getAmount()).isEqualTo(4);
    }

    @Test
    void editorAddsCyclesMovesRemovesAndClears() {
        Block hopper = hopperAt(0);
        FilterEditorHolder editor = new FilterEditorHolder(hopper, List.of(), services().messages(), filters, (p, b) -> null);
        var LEFT = FilterEditorHolder.Click.LEFT;

        // Empty rows show coloured placeholders explaining what to do.
        assertThat(editor.getInventory().getItem(0).getType()).isEqualTo(Material.LIME_STAINED_GLASS_PANE);
        assertThat(editor.getInventory().getItem(9).getType()).isEqualTo(Material.RED_STAINED_GLASS_PANE);

        assertThat(editor.click(0, ItemStack.of(Material.STONE, 32), LEFT)).isTrue();
        assertThat(editor.click(12, ItemStack.of(Material.DIRT), LEFT)).isTrue(); // any empty Deny slot works
        assertThat(editor.filters()).containsExactly(filter(Material.STONE, Mode.ALLOW, Match.EXACT), filter(Material.DIRT, Mode.DENY, Match.EXACT));
        assertThat(editor.getInventory().getItem(9).getType()).isEqualTo(Material.DIRT);

        editor.click(0, null, LEFT);
        editor.click(0, null, LEFT);
        assertThat(editor.filters().getFirst().match()).isEqualTo(Match.SIMILAR);

        // Right-click moves an entry to the other row, keeping its match.
        assertThat(editor.click(0, null, FilterEditorHolder.Click.RIGHT)).isTrue();
        assertThat(editor.filters()).containsExactly(filter(Material.DIRT, Mode.DENY, Match.EXACT), filter(Material.STONE, Mode.DENY, Match.SIMILAR));

        assertThat(editor.click(9, null, FilterEditorHolder.Click.SHIFT)).isTrue();
        assertThat(editor.filters()).hasSize(1);
        assertThat(editor.click(5, null, LEFT)).isFalse();
        assertThat(editor.click(FilterEditorHolder.HELP_SLOT, null, LEFT)).isFalse();
        assertThat(editor.click(FilterEditorHolder.CLEAR_SLOT, null, LEFT)).isTrue();
        assertThat(editor.filters()).isEmpty();
    }

    @Test
    void sneakClickWithEmptyHandOpensTheEditor() {
        Block hopper = hopperAt(0);
        PlayerMock player = server.addPlayer();
        player.setSneaking(true);

        PlayerInteractEvent event = new PlayerInteractEvent(player, Action.RIGHT_CLICK_BLOCK, null, hopper, BlockFace.UP, EquipmentSlot.HAND);
        server.getPluginManager().callEvent(event);

        assertThat(event.useInteractedBlock()).isEqualTo(org.bukkit.event.Event.Result.DENY);
        assertThat(player.getOpenInventory().getTopInventory().getHolder()).isInstanceOf(FilterEditorHolder.class);
    }

    @Test
    void disablingThePluginClosesAnOpenEditorSoItsGhostItemsAreNeverLeftUnguarded() {
        Block hopper = hopperAt(0);
        PlayerMock player = server.addPlayer();
        FilterEditorHolder editor = new FilterEditorHolder(hopper, List.of(filter(Material.DIAMOND, Mode.ALLOW, Match.EXACT)),
                services().messages(), filters, (p, b) -> null);
        player.openInventory(editor.getInventory());

        server.getPluginManager().disablePlugin(plugin);

        assertThat(player.getOpenInventory().getTopInventory()).isNotSameAs(editor.getInventory());
    }

    @ParameterizedTest
    @ValueSource(strings = {"feature", "world"})
    void anOpenEditorStopsSavingWhenSettingsRevokeAccess(String reason) {
        Block hopper = hopperAt(0);
        List<HopperFilter> original = List.of(filter(Material.COAL, Mode.ALLOW, Match.TYPE));
        filters.write(hopper, original);
        PlayerMock player = server.addPlayer();
        FilterEditorHolder editor = openEditorOn(hopper, player);
        switch (reason) {
            case "feature" -> reconfigure("features.hopper-filters", false);
            case "world" -> reconfigure("worlds.blacklist", List.of("world"));
            default -> throw new IllegalArgumentException(reason);
        }

        editor.onClick(player, FilterEditorHolder.CLEAR_SLOT, null, ClickType.LEFT);

        assertThat(filters.read(hopper)).containsExactlyElementsOf(original);
        assertThat(player.getOpenInventory().getTopInventory()).isNotSameAs(editor.getInventory());
    }

    private FilterEditorHolder openEditorOn(Block hopper, PlayerMock player) {
        player.setSneaking(true);
        server.getPluginManager()
                .callEvent(new PlayerInteractEvent(player, Action.RIGHT_CLICK_BLOCK, null, hopper, BlockFace.UP, EquipmentSlot.HAND));
        return (FilterEditorHolder) player.getOpenInventory().getTopInventory().getHolder();
    }

    @Test
    void anOpenEditorSavesNothingOnceThePlayerLosesTheFilterPermission() {
        Block hopper = hopperAt(0);
        filters.write(hopper, List.of(filter(Material.DIAMOND, Mode.ALLOW, Match.EXACT)));
        PlayerMock player = server.addPlayer();
        FilterEditorHolder editor = openEditorOn(hopper, player);

        player.addAttachment(plugin, Permissions.FILTER, false);
        editor.onClick(player, FilterEditorHolder.CLEAR_SLOT, null, ClickType.LEFT);

        assertThat(filters.read(hopper)).containsExactly(filter(Material.DIAMOND, Mode.ALLOW, Match.EXACT));
        assertThat(player.getOpenInventory().getTopInventory()).isNotSameAs(editor.getInventory());
    }

    @Test
    void anOpenEditorSavesNothingOnceAProtectionPluginDeniesTheHopper() {
        Block hopper = hopperAt(0);
        filters.write(hopper, List.of(filter(Material.DIAMOND, Mode.ALLOW, Match.EXACT)));
        PlayerMock player = server.addPlayer();
        FilterEditorHolder editor = openEditorOn(hopper, player);

        server.getPluginManager().registerEvent(PlayerInteractEvent.class, new Listener() {}, EventPriority.HIGHEST,
                (listener, event) -> ((PlayerInteractEvent) event).setUseInteractedBlock(Event.Result.DENY), MockBukkit.createMockPlugin(), true);
        editor.onClick(player, FilterEditorHolder.CLEAR_SLOT, null, ClickType.LEFT);

        assertThat(filters.read(hopper)).containsExactly(filter(Material.DIAMOND, Mode.ALLOW, Match.EXACT));
        assertThat(player.getOpenInventory().getTopInventory()).isNotSameAs(editor.getInventory());
    }

    @Test
    void anOpenEditorLeavesAReplacementHopperAlone() {
        Block hopper = hopperAt(0);
        filters.write(hopper, List.of(filter(Material.DIAMOND, Mode.ALLOW, Match.EXACT)));
        PlayerMock player = server.addPlayer();
        FilterEditorHolder editor = openEditorOn(hopper, player);

        hopper.setType(Material.AIR);
        hopper.setType(Material.HOPPER);
        editor.onClick(player, 0, ItemStack.of(Material.STONE), ClickType.LEFT);

        assertThat(filters.read(hopper)).isEmpty();
        assertThat(player.getOpenInventory().getTopInventory()).isNotSameAs(editor.getInventory());
    }

    @Test
    void anOpenEditorKeepsSavingWhileThePlayerMayEdit() {
        Block hopper = hopperAt(0);
        filters.write(hopper, List.of(filter(Material.DIAMOND, Mode.ALLOW, Match.EXACT)));
        PlayerMock player = server.addPlayer();
        FilterEditorHolder editor = openEditorOn(hopper, player);

        editor.onClick(player, 9, ItemStack.of(Material.DIRT), ClickType.LEFT);
        editor.onClick(player, 0, null, ClickType.SHIFT_LEFT);

        assertThat(filters.read(hopper)).containsExactly(filter(Material.DIRT, Mode.DENY, Match.EXACT));
        assertThat(player.getOpenInventory().getTopInventory()).isSameAs(editor.getInventory());
    }

    @Test
    void sneakClickDeniedByAProtectionPluginAtHighestDoesNotOpenTheEditor() {
        Block hopper = hopperAt(0);
        PlayerMock player = server.addPlayer();
        player.setSneaking(true);
        server.getPluginManager().registerEvent(PlayerInteractEvent.class, new Listener() {}, EventPriority.HIGHEST,
                (listener, event) -> ((PlayerInteractEvent) event).setUseInteractedBlock(Event.Result.DENY), MockBukkit.createMockPlugin(), true);

        server.getPluginManager()
                .callEvent(new PlayerInteractEvent(player, Action.RIGHT_CLICK_BLOCK, null, hopper, BlockFace.UP, EquipmentSlot.HAND));

        // MockBukkit has no top inventory until one is opened.
        assertThat(player.getOpenInventory().getTopInventory()).isNull();
    }

    private void setHopperFilters(boolean enabled) throws IOException {
        plugin.getConfig().set("features.hopper-filters", enabled);
        plugin.saveConfig();
        plugin.reload();
    }

    @Test
    void disablingHopperFiltersOnReloadDropsTheIndexAndDisplays() throws IOException {
        Block hopper = hopperAt(0);
        filters.write(hopper, List.of(filter(Material.STONE, Mode.ALLOW, Match.TYPE)));
        assertThat(filters.index().indexedCount()).isEqualTo(1);

        setHopperFilters(false);

        assertThat(filters.index().get(hopper)).isNull();
        assertThat(filters.index().indexedCount()).isZero();
        assertThat(filters.displays().displayCount()).isZero();
        assertThat(world.getEntitiesByClass(ItemDisplay.class)).isEmpty();
    }

    @Test
    void disabledHopperFiltersNeitherIndexNorSpawnDisplaysButKeepTheStoredFilters() throws IOException {
        setHopperFilters(false);
        Block hopper = hopperAt(0);
        List<HopperFilter> stored = List.of(filter(Material.STONE, Mode.ALLOW, Match.TYPE));

        filters.write(hopper, stored);
        filters.chunkLoaded(hopper.getChunk());

        assertThat(filters.read(hopper)).isEqualTo(stored);
        assertThat(filters.index().get(hopper)).isNull();
        assertThat(filters.index().indexedCount()).isZero();
        assertThat(filters.displays().displayCount()).isZero();
        assertThat(world.getEntitiesByClass(ItemDisplay.class)).isEmpty();
    }

    @Test
    void enablingHopperFiltersOnReloadIndexesStoredFiltersAndSpawnsDisplays() throws IOException {
        setHopperFilters(false);
        Block hopper = hopperAt(0);
        filters.write(hopper, List.of(filter(Material.STONE, Mode.ALLOW, Match.TYPE)));

        setHopperFilters(true);

        assertThat(filters.index().get(hopper)).isNotNull();
        assertThat(filters.index().indexedCount()).isEqualTo(1);
        assertThat(filters.displays().displayCount()).isEqualTo(8);
    }

    @Test
    void breakingAHopperDropsItsIndexEntryAndDisplays() {
        Block hopper = hopperAt(0);
        filters.write(hopper, List.of(filter(Material.STONE, Mode.ALLOW, Match.TYPE)));

        server.getPluginManager().callEvent(new BlockBreakEvent(hopper, server.addPlayer()));

        assertThat(filters.index().get(hopper)).isNull();
        assertThat(filters.displays().displayCount()).isZero();
    }
}
