package com.jamesdpeters.chestsplusplus.filter;

import com.jamesdpeters.chestsplusplus.Permissions;
import com.jamesdpeters.chestsplusplus.core.Services;
import com.jamesdpeters.chestsplusplus.link.LinkService;
import com.jamesdpeters.chestsplusplus.link.SyntheticMoveEvent;
import com.jamesdpeters.chestsplusplus.message.Message;
import lombok.RequiredArgsConstructor;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.inventory.InventoryMoveItemEvent;
import org.bukkit.event.inventory.InventoryPickupItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.event.world.ChunkUnloadEvent;
import org.bukkit.inventory.EquipmentSlot;

/** Hopper filter enforcement, the editor, and index upkeep. */
@RequiredArgsConstructor
public final class FilterListener implements Listener {

    private final Services services;
    private final FilterService filters;
    private final LinkService links;

    private boolean enabled() {
        return services.settings().features().hopperFilters();
    }

    /** Moves that skip {@link FilterTransferListener}, such as a dropper pushing into a filtered hopper. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    void onMove(InventoryMoveItemEvent event) {
        if (event instanceof SyntheticMoveEvent) return;
        CompiledFilter filter = filters.forHopper(event.getDestination());
        if (filter != null && !filter.accepts(event.getItem())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    void onPickup(InventoryPickupItemEvent event) {
        CompiledFilter filter = filters.forHopper(event.getInventory());
        if (filter != null && !filter.accepts(event.getItem().getItemStack())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH)
    void onInteract(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK || links.isFiringSyntheticInteract()) return;
        Block block = event.getClickedBlock();
        Player player = event.getPlayer();
        if (block == null || block.getType() != Material.HOPPER || !player.isSneaking()) return;
        if (!player.getInventory().getItemInMainHand().isEmpty() || !enabled()) return;
        if (event.useInteractedBlock() == Event.Result.DENY) return;
        event.setUseInteractedBlock(Event.Result.DENY);
        event.setUseItemInHand(Event.Result.DENY);
        if (event.getHand() != EquipmentSlot.HAND) return;
        Message refusal = !player.hasPermission(Permissions.FILTER)
                ? Message.ERROR_NO_PERMISSION
                : services.settings().isBlacklisted(block.getWorld().getName())
                        ? Message.ERROR_WORLD_BLACKLISTED
                        : null;
        if (refusal != null) services.send(player, refusal);
        else player.openInventory(new FilterEditorHolder(block, filters.read(block), services.messages(), filters).getInventory());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    void onBreak(BlockBreakEvent event) {
        if (event.getBlock().getType() == Material.HOPPER) filters.removed(event.getBlock());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    void onBlockExplode(BlockExplodeEvent event) {
        event.blockList().stream().filter(b -> b.getType() == Material.HOPPER).forEach(filters::removed);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    void onEntityExplode(EntityExplodeEvent event) {
        event.blockList().stream().filter(b -> b.getType() == Material.HOPPER).forEach(filters::removed);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    void onChunkLoad(ChunkLoadEvent event) {
        filters.chunkLoaded(event.getChunk());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    void onChunkUnload(ChunkUnloadEvent event) {
        filters.chunkUnloaded(event.getChunk());
    }
}
