package com.jamesdpeters.chestsplusplus.filter;

import com.jamesdpeters.chestsplusplus.Permissions;
import com.jamesdpeters.chestsplusplus.core.Items;
import com.jamesdpeters.chestsplusplus.core.Services;
import com.jamesdpeters.chestsplusplus.link.ProtectionCheck;
import com.jamesdpeters.chestsplusplus.link.SyntheticMoveEvent;
import com.jamesdpeters.chestsplusplus.message.Message;
import io.papermc.paper.event.inventory.PrepareHopperTransferEvent;
import lombok.RequiredArgsConstructor;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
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
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.Nullable;

/** Hopper filter enforcement, the editor, and index upkeep. */
@RequiredArgsConstructor
public final class FilterListener implements Listener {

    private final Services services;
    private final FilterService filters;
    private final ProtectionCheck protection;

    /** Leave slot order, sided extraction rules and the move itself to Paper. */
    @EventHandler(priority = EventPriority.HIGH)
    void onPrepareTransfer(PrepareHopperTransferEvent event) {
        CompiledFilter filter = filters.forHopper(event.getDestination());
        if (filter == null) return;
        Inventory source = event.getSource();
        for (int slot = 0, size = source.getSize(); slot < size; slot++) {
            if (!event.isSlotAllowed(slot)) continue;
            ItemStack item = source.getItem(slot);
            if (Items.present(item) && !filter.accepts(item)) event.setSlotAllowed(slot, false);
        }
    }

    /** Also covers droppers and AutoCraft output checks. A relayed lock check repeats a move we already judge. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    void onMove(InventoryMoveItemEvent event) {
        if (event instanceof SyntheticMoveEvent synthetic && synthetic.relayed()) return;
        CompiledFilter filter = filters.forHopper(event.getDestination());
        if (filter != null && !filter.accepts(event.getItem())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    void onPickup(InventoryPickupItemEvent event) {
        CompiledFilter filter = filters.forHopper(event.getInventory());
        if (filter != null && !filter.accepts(event.getItem().getItemStack())) event.setCancelled(true);
    }

    /** At MONITOR, like {@link LinkService#claimNodeClick}: the DENY cancels the event, so every protection plugin must have passed it first. */
    @EventHandler(priority = EventPriority.MONITOR)
    void onInteract(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK || protection.isFiringSyntheticInteract()) return;
        Block block = event.getClickedBlock();
        Player player = event.getPlayer();
        if (block == null || block.getType() != Material.HOPPER || !player.isSneaking()) return;
        if (!player.getInventory().getItemInMainHand().isEmpty() || !filters.enabled()) return;
        if (event.useInteractedBlock() == Event.Result.DENY) return;
        event.setUseInteractedBlock(Event.Result.DENY);
        event.setUseItemInHand(Event.Result.DENY);
        if (event.getHand() != EquipmentSlot.HAND) return;
        Message refusal = editRefusal(player, block, true);
        if (refusal != null) services.send(player, refusal);
        else player.openInventory(new FilterEditorHolder(block, filters.read(block), services.messages(), filters, this::editRefusal).getInventory());
    }

    private @Nullable Message editRefusal(Player player, Block hopper) {
        return editRefusal(player, hopper, false);
    }

    /**
     * Why {@code player} may not edit {@code hopper}'s filters, or null if they may. The open editor asks again before every save. The
     * protection check runs last as it fires an event.
     *
     * @param protectionChecked true only for a real right-click on {@code hopper} that no plugin denied
     */
    private @Nullable Message editRefusal(Player player, Block hopper, boolean protectionChecked) {
        if (!filters.enabled()) return Message.ERROR_FEATURE_DISABLED;
        if (!player.hasPermission(Permissions.FILTER)) return Message.ERROR_NO_PERMISSION;
        if (services.settings().isBlacklisted(hopper.getWorld().getName())) return Message.ERROR_WORLD_BLACKLISTED;
        if (!protectionChecked && !protection.passes(player, hopper, BlockFace.UP)) return Message.ERROR_PROTECTED;
        return null;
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
