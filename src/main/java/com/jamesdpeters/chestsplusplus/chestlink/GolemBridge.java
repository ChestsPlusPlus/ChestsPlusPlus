package com.jamesdpeters.chestsplusplus.chestlink;

import com.jamesdpeters.chestsplusplus.core.Items;
import com.jamesdpeters.chestsplusplus.core.PaperApi;
import com.jamesdpeters.chestsplusplus.core.Services;
import com.jamesdpeters.chestsplusplus.model.ChestLinkGroup;
import io.papermc.paper.event.entity.ItemTransportingEntityValidateTargetEvent;
import java.util.Map;
import java.util.WeakHashMap;
import lombok.RequiredArgsConstructor;
import org.bukkit.GameEvent;
import org.bukkit.block.Block;
import org.bukkit.entity.CopperGolem;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.world.GenericGameEvent;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.Nullable;

/**
 * Copper golems ↔ ChestLinks. A golem works on the block's own container, which stays empty for a linked block, and Paper has no way
 * to substitute it. Instead, when a golem opens a linked block, items go straight between the group and the golem's hand: the golem
 * then skips the empty container and carries on as if it had used it.
 */
@RequiredArgsConstructor
public final class GolemBridge implements Listener {

    /** Vanilla's copper golem carry limit. */
    static final int LOAD = 16;
    /** How far from the opened block the interacting golem can stand. */
    private static final double REACH = 2.5;

    private final Services services;
    private final ChestLinkService chestLinks;
    /** The linked block each golem last chose as its target. Weak keys, since golems unload without telling us. */
    private final Map<CopperGolem, Block> targets = new WeakHashMap<>();

    private boolean enabled() {
        var features = services.settings().features();
        return features.copperGolems() && features.chestlinks();
    }

    /**
     * Paper fires this several times per tick per searching golem, so non-linked blocks cost one hash lookup. Applies vanilla's rules to
     * the group rather than the empty container, and turns golems away entirely when golems or ChestLinks are off so nothing lands in it. Only
     * ever narrows: the event starts allowed, so a refusal here came from another plugin, such as a lock on the linked block.
     */
    @EventHandler
    void onValidate(ItemTransportingEntityValidateTargetEvent event) {
        if (!event.isAllowed() || !(services.groupAt(event.getBlock()) instanceof ChestLinkGroup group)) return;
        if (!enabled() || !(event.getEntity() instanceof CopperGolem golem)) {
            event.setAllowed(false);
            return;
        }
        ItemStack held = golem.getEquipment().getItemInMainHand();
        event.setAllowed(held.isEmpty() ? !group.inventory().isEmpty() : accepts(group.inventory(), held));
    }

    /**
     * Records each golem's chosen target, since older Paper builds omit the opener. A golem only validates a
     * block nearer than its best so far, so its last allowed block is the one it heads for. Same hot path as {@link #onValidate}.
     */
    @EventHandler(priority = EventPriority.MONITOR)
    void onValidated(ItemTransportingEntityValidateTargetEvent event) {
        if (!(event.getEntity() instanceof CopperGolem golem)) return;
        if (!event.isAllowed()) {
            targets.remove(golem, event.getBlock());
            return;
        }
        if (services.groupAt(event.getBlock()) instanceof ChestLinkGroup) {
            targets.put(golem, event.getBlock());
        } else {
            targets.remove(golem);
        }
    }

    /**
     * Paper 26.3 build 195 made opening synchronous: the golem is known but sets its interaction state after the event.
     * Earlier builds send a delayed event without the opener, by which time the state is already set.
     */
    @EventHandler
    void onGameEvent(GenericGameEvent event) {
        GameEvent type = event.getEvent();
        boolean open = type == GameEvent.CONTAINER_OPEN;
        if (!open && type != GameEvent.CONTAINER_CLOSE) return;
        Block block = event.getLocation().getBlock();
        if (!(services.groupAt(block) instanceof ChestLinkGroup group) || !enabled()) return;
        if (!open) {
            chestLinks.absorbPhysicalContents(group, block);
        } else if (event.getEntity() instanceof CopperGolem golem) {
            if (block.equals(targets.get(golem))) services.mainThread().nextTick(() -> {
                if (golem.isValid() && enabled() && services.groupAt(block) == group && targets.remove(golem, block)) transfer(group, golem);
            });
        } else if (event.getEntity() == null) {
            CopperGolem golem = interactingGolem(block);
            if (golem != null) transfer(group, golem);
        }
    }

    private void transfer(ChestLinkGroup group, CopperGolem golem) {
        switch (golem.getGolemState()) {
            case GETTING_NO_ITEM -> handOut(group, golem.getEquipment());
            case DROPPING_ITEM, DROPPING_NO_ITEM -> takeIn(group, golem.getEquipment());
            default -> {}
        }
    }

    /** The golem that chose this block, if it's now interacting with it. Nearness alone could pick a golem working the next chest. */
    private @Nullable CopperGolem interactingGolem(Block block) {
        CopperGolem golem = block.getWorld()
                .getNearbyEntitiesByType(CopperGolem.class, block.getLocation().toCenterLocation(), REACH,
                        nearby -> nearby.getGolemState() != CopperGolem.State.IDLE && block.equals(targets.get(nearby)))
                .stream()
                .findFirst()
                .orElse(null);
        if (golem != null) targets.remove(golem);
        return golem;
    }

    /** Hands an empty-handed golem up to a load of the group's first stack. */
    private void handOut(ChestLinkGroup group, EntityEquipment equipment) {
        if (!equipment.getItemInMainHand().isEmpty()) return;
        Inventory inventory = group.inventory();
        for (int slot = 0; slot < inventory.getSize(); slot++) {
            ItemStack stack = inventory.getItem(slot);
            if (!Items.present(stack)) continue;
            int amount = Math.min(LOAD, stack.getAmount());
            equipment.setItemInMainHand(stack.asQuantity(amount));
            inventory.setItem(slot, stack.getAmount() == amount ? null : stack.asQuantity(stack.getAmount() - amount));
            chestLinks.changed(group);
            return;
        }
    }

    /** Takes what fits of the golem's load into the group; anything left is absorbed when the golem closes the block. */
    private void takeIn(ChestLinkGroup group, EntityEquipment equipment) {
        ItemStack held = equipment.getItemInMainHand();
        if (held.isEmpty()) return;
        Map<Integer, ItemStack> left = group.inventory().addItem(held.clone());
        equipment.setItemInMainHand(left.values().stream().findFirst().orElse(null));
        chestLinks.changed(group);
    }

    /** Vanilla's rule for a golem's drop-off: the container is empty, or already holds the item and has room for some of it. */
    static boolean accepts(Inventory inventory, ItemStack held) {
        if (inventory.isEmpty()) return true;
        boolean similar = false;
        boolean room = false;
        for (ItemStack stack : PaperApi.contents(inventory)) {
            if (!Items.present(stack)) {
                room = true;
            } else if (stack.isSimilar(held)) {
                similar = true;
                room |= stack.getAmount() < stack.getMaxStackSize();
            }
        }
        return similar && room;
    }
}
