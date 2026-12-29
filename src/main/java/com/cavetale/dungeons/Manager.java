package com.cavetale.dungeons;

import com.cavetale.core.event.player.PluginPlayerEvent;
import com.cavetale.core.font.VanillaItems;
import com.cavetale.core.item.ItemKinds;
import com.cavetale.core.struct.Cuboid;
import com.cavetale.core.struct.Vec3i;
import com.cavetale.mytems.Mytems;
import com.cavetale.structure.cache.Structure;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Random;
import java.util.concurrent.ThreadLocalRandom;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.Chest;
import org.bukkit.block.CreatureSpawner;
import org.bukkit.block.TrialSpawner;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockDispenseLootEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.SpawnerSpawnEvent;
import org.bukkit.event.entity.TrialSpawnerSpawnEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.world.LootGenerateEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.CompassMeta;
import org.bukkit.persistence.PersistentDataType;
import static com.cavetale.core.exploits.PlayerPlacedBlocks.isPlayerPlaced;
import static com.cavetale.dungeons.DungeonsPlugin.DUNGEON_KEY;
import static com.cavetale.dungeons.DungeonsPlugin.dungeonsPlugin;
import static com.cavetale.mytems.loot.Loot.loot;
import static com.cavetale.mytems.util.Text.formatDouble;
import static com.cavetale.structure.StructurePlugin.structureCache;
import static net.kyori.adventure.text.Component.text;
import static net.kyori.adventure.text.Component.textOfChildren;
import static net.kyori.adventure.text.format.NamedTextColor.*;

@Getter @RequiredArgsConstructor
final class Manager implements Listener {
    private static final int MIN_DUNGEON_LENGTH = 12;

    private final String worldName;
    private final Random random = ThreadLocalRandom.current();

    @EventHandler
    public void onPlayerInteract(PlayerInteractEvent event) {
        onPlayerInteractChest(event);
        onPlayerInteractCompass(event);
    }

    /**
     * Listen for chest opening to see if one ouf our dungeon chests
     * with the custom LootTable tag is being opened.
     *
     * Policy: The first chest opened within any dungeon will be
     * populated with bonus loot.  The DungeonLootEvent and
     * PluginPlayerEvent are called.  After that, the dungeon will be
     * marked as looted, so that all additional chests will not
     * contain bonus loot.
     */
    protected void onPlayerInteractChest(PlayerInteractEvent event) {
        if (event.useInteractedBlock() == Event.Result.DENY) return;
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK && event.getAction() != Action.LEFT_CLICK_BLOCK) return;
        if (event.getHand() != EquipmentSlot.HAND) return;
        Block block = event.getClickedBlock();
        if (block == null) return;
        if (!block.getWorld().getName().equals(worldName)) return;
        if (isPlayerPlaced(block)) return;
        BlockState state = block.getState();
        if (!(state instanceof Chest chest)) return;
        // Check and update structure
        Structure structure = structureCache().at(block);
        if (structure == null || !DUNGEON_KEY.equals(structure.getKey())) return;
        Dungeon dungeon = structure.getJsonData(Dungeon.class, Dungeon::new);
        if (dungeon.isRaided()) return;
        dungeon.setRaided(true);
        structure.saveJsonData();
        // Clear chest
        chest.setLootTable(null);
        chest.update();
        final Inventory inventory = chest.getInventory();
        inventory.clear();
        final Player player = event.getPlayer();
        PluginPlayerEvent.Name.DUNGEON_LOOT.call(dungeonsPlugin(), player);
        if (structure.getBoundingBox().getSizeX() >= MIN_DUNGEON_LENGTH && structure.getBoundingBox().getSizeZ() >= MIN_DUNGEON_LENGTH) {
            event.setCancelled(true);
            Bukkit.getScheduler().runTask(dungeonsPlugin(), () -> {
                    final org.bukkit.block.data.type.TrialSpawner blockData = (org.bukkit.block.data.type.TrialSpawner) Material.TRIAL_SPAWNER.createBlockData();
                    blockData.setOminous(true);
                    block.setBlockData(blockData);
                    if (block.getState() instanceof TrialSpawner trialSpawner) {
                        trialSpawner.setOminous(true);
                        trialSpawner.startTrackingPlayer(player);
                        trialSpawner.getOminousConfiguration().setBaseSimultaneousEntities(4);
                        trialSpawner.getOminousConfiguration().setBaseSpawnsBeforeCooldown(16);
                        trialSpawner.getOminousConfiguration().setSpawnRange(6);
                        trialSpawner.getOminousConfiguration().setSpawnedType(SpawnedTypes.trialSpawner(random));
                        trialSpawner.update();
                    }
                    final Location center = block.getLocation().add(0.5, 0.5, 0.5);
                    block.getWorld().playSound(center, Sound.BLOCK_TRIAL_SPAWNER_OMINOUS_ACTIVATE, 2f, 1f);
                    block.getWorld().spawnParticle(Particle.WHITE_SMOKE, center, 64, 0.35, 0.35, 0.35, 0.1);
                    block.getWorld().spawnParticle(Particle.LARGE_SMOKE, center, 32, 0.25, 0.25, 0.25, 0.1);
                });
        } else {
            fillRewardChest(chest, inventory, player, dungeon, structure.getBoundingBox(), 1);
        }
    }

    /**
     * Make sure loot cannot generate in the dungeon chests
     * prematurely, for example using a hopper.
     */
    @EventHandler(ignoreCancelled = false, priority = EventPriority.LOW)
    private void onLootGenerateInUnlootedDungeon(LootGenerateEvent event) {
        if (!event.getWorld().getName().equals(worldName)) return;
        if (!(event.getInventoryHolder() instanceof Chest chest)) return;
        final Block block = chest.getBlock();
        Structure structure = structureCache().at(block);
        if (structure == null || !DUNGEON_KEY.equals(structure.getKey())) return;
        Dungeon dungeon = structure.getJsonData(Dungeon.class, Dungeon::new);
        if (dungeon.isRaided()) return;
        event.setCancelled(true);
        dungeonsPlugin().getLogger().info("Deny " + event.getEventName() + " " + worldName + " " + block.getX() + " " + block.getY() + " " + block.getZ());
    }

    private void fillRewardChest(final Chest chest, final Inventory inventory, final Player player,
                                 final Dungeon dungeon, final Cuboid boundingBox, final int rareChance) {
        final Block block = chest.getBlock();
        final ItemStack prize = getLootPoolItem(1, 1, rareChance);
        final List<ItemStack> eventLoot = new ArrayList<>();
        if (player != null) {
            new DungeonLootEvent(block, player, dungeon, boundingBox, eventLoot).callEvent();
        }

        final int columns = 9;
        final int rows = inventory.getSize() / columns;
        final int center = ((rows - 1) / 2) * columns + columns / 2;
        inventory.setItem(center, prize);
        if (random.nextInt(3) == 0) {
            inventory.setItem(center + columns, Mytems.KITTY_COIN.createItemStack());
        }
        int gold = 0;
        int silver = 0;
        for (int i = 0; i < 15; i += 1) {
            if (random.nextBoolean()) {
                continue;
            } else if (random.nextBoolean()) {
                gold += 1;
            } else {
                silver += 1;
            }
        }
        if (silver > 0) inventory.setItem(center - 1, Mytems.SILVER_COIN.createItemStack(silver));
        if (gold > 0) inventory.setItem(center + 1, Mytems.GOLDEN_COIN.createItemStack(gold));

        final List<Integer> eventSlots = new ArrayList<>();
        for (final int column : new int[] {0, 8, 1, 7, 2, 6, 3, 5, 4}) {
            for (int row = 0; row < rows; row += 1) {
                final int slot = row * columns + column;
                if (slot != center && slot != center - 1 && slot != center + 1 && slot != center + columns
                    && inventory.getItem(slot) == null) {
                    eventSlots.add(slot);
                }
            }
        }
        placeEventLoot(inventory, eventSlots, eventLoot, block);
        fillEmptySlots(inventory);
        dungeonsPlugin().getLogger().info("Dungeon bonus item: " + prize.getAmount() + "x " + ItemKinds.name(prize)
                                          + (player != null ? " for " + player.getName() : ""));
    }

    /**
     * Fill all remaining slots with single gems so the chest does not
     * look like it was already looted: 1-3 rubies, the rest diamonds.
     */
    private void fillEmptySlots(final Inventory inventory) {
        final List<Integer> emptySlots = new ArrayList<>();
        for (int slot = 0; slot < inventory.getSize(); slot += 1) {
            final ItemStack item = inventory.getItem(slot);
            if (item == null || item.isEmpty()) emptySlots.add(slot);
        }
        Collections.shuffle(emptySlots, random);
        final int rubies = 1 + random.nextInt(3);
        for (int i = 0; i < emptySlots.size(); i += 1) {
            final ItemStack gem = i < rubies
                ? Mytems.RUBY.createItemStack()
                : new ItemStack(Material.DIAMOND);
            inventory.setItem(emptySlots.get(i), gem);
        }
    }

    private void placeEventLoot(final Inventory inventory, final List<Integer> slots,
                                final List<ItemStack> loot, final Block block) {
        int nextSlot = 0;
        int dropped = 0;
        for (final ItemStack item : loot) {
            if (item == null || item.getType().isAir() || item.getAmount() <= 0) continue;
            final int max = Math.min(item.getMaxStackSize(), inventory.getMaxStackSize());
            int remaining = item.getAmount();
            while (remaining > 0 && nextSlot < slots.size()) {
                final int amount = Math.min(max, remaining);
                inventory.setItem(slots.get(nextSlot++), item.asQuantity(amount));
                remaining -= amount;
            }
            // Keep each contribution in its own slot unless the chest fills up.
            for (int i = 0; remaining > 0 && i < nextSlot; i += 1) {
                final int slot = slots.get(i);
                final ItemStack stack = inventory.getItem(slot);
                if (stack == null || !stack.isSimilar(item) || stack.getAmount() >= max) continue;
                final int amount = Math.min(max - stack.getAmount(), remaining);
                inventory.setItem(slot, stack.asQuantity(stack.getAmount() + amount));
                remaining -= amount;
            }
            while (remaining > 0) {
                final int amount = Math.min(max, remaining);
                block.getWorld().dropItemNaturally(block.getLocation().add(0.5, 1.0, 0.5), item.asQuantity(amount));
                dropped += amount;
                remaining -= amount;
            }
        }
        if (dropped > 0) {
            dungeonsPlugin().getLogger().warning("Dropped " + dropped + " dungeon loot items beside the full chest at " + block.getLocation());
        }
    }

    private ItemStack getLootPoolItem(int dudChance, int treasureChance, int rareChance) {
        final List<List<ItemStack>> pool = getLootPool(dudChance, treasureChance, rareChance);
        final List<ItemStack> pool2 = pool.get(random.nextInt(pool.size()));
        ItemStack item = pool2.get(random.nextInt(pool2.size()));
        if (item.getAmount() > 1) {
            item.setAmount(1 + random.nextInt(item.getAmount()));
        }
        return item;
    }

    private static List<List<ItemStack>> getLootPool(int dudChance, int treasureChance, int rareChance) {
        List<List<ItemStack>> result = new ArrayList<>();
        if (dudChance > 0) {
            final List<ItemStack> dud = new ArrayList<>();
            dud.add(new ItemStack(Material.SPONGE, 16));
            dud.add(new ItemStack(Material.BONE, 64));
            dud.add(new ItemStack(Material.BONE_BLOCK, 64));
            dud.add(new ItemStack(Material.GUNPOWDER, 64));
            dud.add(new ItemStack(Material.BLAZE_ROD, 64));
            dud.add(new ItemStack(Material.TNT, 64));
            dud.add(new ItemStack(Material.ARROW, 64));
            dud.add(new ItemStack(Material.WITHER_SKELETON_SKULL));
            dud.add(new ItemStack(Material.SADDLE));
            dud.add(new ItemStack(Material.GHAST_TEAR, 16));
            dud.add(Mytems.COPPER_COIN.createItemStack(64));
            for (int i = 0; i < dudChance; i += 1) {
                result.add(dud);
            }
        }
        if (treasureChance > 0) {
            final List<ItemStack> treasure = new ArrayList<>();
            treasure.add(new ItemStack(Material.ENCHANTED_GOLDEN_APPLE));
            treasure.add(new ItemStack(Material.TOTEM_OF_UNDYING));
            treasure.add(new ItemStack(Material.SHULKER_SHELL, 10));
            treasure.add(Mytems.DIAMOND_COIN.createItemStack(10));
            treasure.add(new ItemStack(Material.TINTED_GLASS, 64));
            for (int i = 0; i < treasureChance; i += 1) {
                result.add(treasure);
            }
        }
        if (rareChance > 0) {
            final List<ItemStack> rare = new ArrayList<>();
            rare.add(new ItemStack(Material.NETHER_STAR));
            rare.add(new ItemStack(Material.DRAGON_EGG));
            rare.add(new ItemStack(Material.ELYTRA));
            rare.add(new ItemStack(Material.HEART_OF_THE_SEA));
            rare.add(new ItemStack(Material.HEAVY_CORE));
            rare.add(new ItemStack(Material.END_PORTAL_FRAME));
            loot().populatePrimeLoot(rare, 1);
            for (int i = 0; i < rareChance; i += 1) {
                result.add(rare);
            }
        }
        if (result.isEmpty()) {
            throw new IllegalStateException("Loot pool is empty dud:" + dudChance + " treasure:" + treasureChance + " rare:" + rareChance);
        }
        return result;
    }

    /**
     * Compass points toward the nearest dungeon as long as player is
     * level with or lower than it.
     */
    public void onPlayerInteractCompass(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK
            && event.getAction() != Action.RIGHT_CLICK_AIR) {
            return;
        }
        Player player = event.getPlayer();
        if (!player.getWorld().getName().equals(worldName)) return;
        ItemStack item = event.getItem();
        if (item == null || item.getType() != Material.COMPASS) return;
        if (Mytems.forItem(item) != null) return;
        if (item.hasItemMeta() && item.getItemMeta() instanceof CompassMeta meta) return;
        Location location = player.getLocation();
        if (location.getBlockY() > 48) {
            Component message = textOfChildren(text("You are too high up to locate ", RED),
                                               Mytems.CAVETALE_DUNGEON,
                                               text("Cavetale Dungeons", RED));
            player.sendMessage(message);
            player.sendActionBar(message);
            player.playSound(player.getEyeLocation(),
                             Sound.UI_BUTTON_CLICK, SoundCategory.MASTER,
                             0.5f, 2.0f);
            return;
        }
        final int margin = 256;
        List<Structure> structures = structureCache().within(worldName,
                                                             new Cuboid(location.getBlockX() - margin,
                                                                        location.getWorld().getMinHeight(),
                                                                        location.getBlockZ() - margin,
                                                                        location.getBlockX() + margin,
                                                                        location.getWorld().getMaxHeight(),
                                                                        location.getBlockZ() + margin),
                                                             DUNGEON_KEY);
        if (structures.isEmpty()) {
            player.sendMessage(text("There are no dungeons in range", RED));
            return;
        }
        Structure structure = null;
        int minDistance = Integer.MAX_VALUE;
        final Vec3i playerVec = Vec3i.of(location);
        for (Structure it : structures) {
            if (it.isDiscovered()) {
                continue;
            }
            final Vec3i dungeonVec = it.getBoundingBox().getCenter();
            final int dist = dungeonVec.distanceSquared(playerVec);
            if (dist < minDistance) {
                structure = it;
                minDistance = dist;
            }
        }
        if (structure == null) {
            player.sendMessage(text("There are no dungeons in range", RED));
            return;
        }
        Cuboid boundingBox = structure.getBoundingBox();
        int tx = (boundingBox.ax + boundingBox.bx) / 2;
        int tz = (boundingBox.az + boundingBox.bz) / 2;
        int dx = tx - location.getBlockX();
        int dz = tz - location.getBlockZ();
        Location target = new Location(location.getWorld(), (double) tx, location.getY(), (double) tz);
        player.setCompassTarget(target);
        if (Math.abs(dx) < 8 && Math.abs(dz) < 8) {
            player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_BELL, SoundCategory.MASTER, 0.5f, 0.7f);
            Component message = textOfChildren(text("A ", GOLD),
                                               Mytems.CAVETALE_DUNGEON,
                                               text("Cavetale Dungeon", AQUA),
                                               text(" is very close!", GOLD));
            player.sendMessage(message);
            player.sendActionBar(message);
        } else {
            player.playSound(player.getLocation(), Sound.UI_TOAST_IN, SoundCategory.MASTER, 0.5f, 2.0f);
            Component message = textOfChildren(text("Your ", GOLD),
                                               VanillaItems.COMPASS, text("Compass", AQUA),
                                               text(" points to a nearby ", GOLD),
                                               Mytems.CAVETALE_DUNGEON,
                                               text("Cavetale Dungeon", AQUA));
            player.sendMessage(message);
            player.sendActionBar(message);
        }
    }

    private static final NamespacedKey SPAWNED_KEY = NamespacedKey.fromString("dungeons:spawned");

    @EventHandler(ignoreCancelled = false, priority = EventPriority.NORMAL)
    private void onSpawnerSpawn(SpawnerSpawnEvent event) {
        final Block block = event.getSpawner().getBlock();
        if (!block.getWorld().getName().equals(worldName)) return;
        Structure structure = structureCache().at(block);
        if (structure == null || !DUNGEON_KEY.equals(structure.getKey())) return;
        Bukkit.getScheduler().runTask(dungeonsPlugin(), () -> {
                if (!(block.getState() instanceof CreatureSpawner spawner)) return;
                int spawned = spawner.getPersistentDataContainer().getOrDefault(SPAWNED_KEY, PersistentDataType.INTEGER, 0);
                spawner.getPersistentDataContainer().set(SPAWNED_KEY, PersistentDataType.INTEGER, spawned + 1);
                final EntityType spawnedType = SpawnedTypes.dungeonSpawner(random);
                spawner.setSpawnedType(spawnedType);
                spawner.update();
                if (spawned > 10) {
                    double blastChance = 1.0 - 10.0 / spawned;
                    if (random.nextDouble() < blastChance) {
                        dungeonsPlugin().getLogger().info("Exploding spawner at"
                                                          + " " + block.getX()
                                                          + " " + block.getY()
                                                          + " " + block.getZ());
                        block.setType(Material.AIR);
                        block.getWorld().createExplosion(block.getLocation().add(0.5, 0.5, 0.5), 6f);
                    }
                }
            });
    }

    @EventHandler(ignoreCancelled = false, priority = EventPriority.NORMAL)
    private void onTrialSpawnerSpawn(TrialSpawnerSpawnEvent event) {
        final Block block = event.getTrialSpawner().getBlock();
        if (!block.getWorld().getName().equals(worldName)) return;
        Structure structure = structureCache().at(block);
        if (structure == null || !DUNGEON_KEY.equals(structure.getKey())) return;
        if (!structure.getBoundingBox().contains(event.getEntity().getLocation())) {
            event.setCancelled(true);
            return;
        }
        if (event.getEntity() instanceof Mob mob) {
            double health = 0.0;
            double damage = 0.0;
            double armor = 0.0;
            for (Player player : event.getTrialSpawner().getTrackedPlayers()) {
                health = Math.max(health, player.getAttribute(Attribute.MAX_HEALTH).getValue());
                damage = Math.max(damage, player.getAttribute(Attribute.ATTACK_DAMAGE).getValue());
                armor = Math.max(armor, player.getAttribute(Attribute.ARMOR).getValue() * 0.75);
            }
            final AttributeInstance maxHealthAttribute = mob.getAttribute(Attribute.MAX_HEALTH);
            if (maxHealthAttribute != null) {
                maxHealthAttribute.setBaseValue(Math.max(health, maxHealthAttribute.getBaseValue()));
                mob.setHealth(health);
            }
            final AttributeInstance attackDamageAttribute = mob.getAttribute(Attribute.ATTACK_DAMAGE);
            if (attackDamageAttribute != null) {
                attackDamageAttribute.setBaseValue(Math.max(damage, attackDamageAttribute.getBaseValue()));
            }
            final AttributeInstance armorAttribute = mob.getAttribute(Attribute.ARMOR);
            if (armorAttribute != null) {
                armorAttribute.setBaseValue(Math.max(armor, armorAttribute.getBaseValue()));
            }
            dungeonsPlugin().getLogger().info(event.getEventName()
                                              + " health:" + formatDouble(health)
                                              + " damage:" + formatDouble(damage)
                                              + " armor:" + formatDouble(armor));
        }
        Bukkit.getScheduler().runTask(dungeonsPlugin(), () -> {
                if (!(block.getState() instanceof TrialSpawner trialSpawner)) return;
                trialSpawner.getOminousConfiguration().setSpawnedType(SpawnedTypes.trialSpawner(random));
                trialSpawner.update();
            });
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.NORMAL)
    private void onEntityExplode(EntityExplodeEvent event) {
        if (!event.getEntity().getWorld().getName().equals(worldName)) return;
        onExplode(event.blockList());
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.NORMAL)
    private void onBlockExplode(BlockExplodeEvent event) {
        if (!event.getBlock().getWorld().getName().equals(worldName)) return;
        onExplode(event.blockList());
    }

    private void onExplode(Iterable<Block> blockList) {
        for (Iterator<Block> iter = blockList.iterator(); iter.hasNext();) {
            final Block block = iter.next();
            final Structure structure = structureCache().at(block);
            if (structure == null || !DUNGEON_KEY.equals(structure.getKey())) continue;
            if (block.getState() instanceof Chest) {
                iter.remove();
            }
        }
    }

    /**
     * The trial spawner has been defeated, and now the loot spawns.
     */
    @EventHandler(ignoreCancelled = true, priority = EventPriority.NORMAL)
    private void onBlockDispenseLoot(BlockDispenseLootEvent event) {
        final Block block = event.getBlock();
        if (!block.getWorld().getName().equals(worldName)) return;
        final Structure structure = structureCache().at(block);
        if (structure == null || !DUNGEON_KEY.equals(structure.getKey())) return;
        final Dungeon dungeon = structure.getJsonData(Dungeon.class, Dungeon::new);
        if (!dungeon.isRaided()) return;
        if (!(event.getBlock().getState() instanceof TrialSpawner trialSpawner)) return;
        Player pl = null;
        for (Player p : trialSpawner.getTrackedPlayers()) {
            pl = p;
            break;
        }
        final Player player = pl;
        event.setCancelled(true);
        Bukkit.getScheduler().runTask(dungeonsPlugin(), () -> {
                block.setType(Material.CHEST);
                if (!(block.getState() instanceof Chest chest)) return;
                fillRewardChest(chest, chest.getInventory(), player, dungeon, structure.getBoundingBox(), 6);
            });
    }
}
