package com.jamesdpeters.chestsplusplus.filter;

import io.papermc.paper.event.inventory.PrepareHopperTransferEvent;
import lombok.RequiredArgsConstructor;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

/**
 * Lets a filtered hopper pass over the items its filter rejects, so it moves the first one the filter accepts instead of stalling. A
 * listener of its own: MockBukkit has no {@link PrepareHopperTransferEvent}, and a missing event type stops the whole listener registering.
 */
@RequiredArgsConstructor
public final class FilterTransferListener implements Listener {

    private final FilterService filters;

    /** Hot path, before every hopper transfer: one hash lookup for an unfiltered hopper. */
    @EventHandler(priority = EventPriority.HIGH)
    void onPrepareTransfer(PrepareHopperTransferEvent event) {
        CompiledFilter filter = filters.forHopper(event.getDestination());
        if (filter == null) return;
        Inventory source = event.getSource();
        for (int slot = 0; slot < source.getSize(); slot++) {
            ItemStack item = source.getItem(slot);
            if (item != null && !item.isEmpty() && !filter.accepts(item)) event.setSlotAllowed(slot, false);
        }
    }
}
