package com.cavetale.dungeons;

import com.cavetale.core.struct.Cuboid;
import java.util.List;
import lombok.Getter;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.bukkit.inventory.ItemStack;

/**
 * Called when a dungeon reward chest is being filled. The loot list
 * starts empty and accepts bonus items from listeners.
 */
@Getter @RequiredArgsConstructor
public final class DungeonLootEvent extends Event {
    private final Block block;
    private final Player player;
    private final Dungeon dungeon;
    private final Cuboid boundingBox;
    private final List<ItemStack> loot;

    @Getter private static HandlerList handlerList = new HandlerList();

    @Override
    public HandlerList getHandlers() {
        return handlerList;
    }

    /**
     * Queue an item for placement in the reward chest. Overflow may be
     * dropped beside the chest.
     * @param item the item
     * @return true once the item has been queued
     */
    public boolean addItem(@NonNull ItemStack item) {
        loot.add(item);
        return true;
    }
}
