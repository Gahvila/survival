package net.gahvila.survival.SkullFinder;

import net.gahvila.survival.survival;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Directional;
import org.bukkit.block.data.Rotatable;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.io.File;
import java.io.IOException;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import static net.gahvila.gahvilacore.utils.MiniMessageUtils.toMM;

/**
 * Manages skull spawn locations, daily skull rolls, player reward points,
 * proximity sound cues, and the admin glow visualizer for Skull Finder.
 */
public class SkullFinderManager implements Listener {

    private static final double MAX_TARGET_DISTANCE = 10.0;
    private static final double AMBIENT_SOUND_RADIUS_SQ = 12.0 * 12.0;
    private static final Color VISUALIZER_GLOW_COLOR = Color.AQUA;
    private static final Color ACTIVE_GLOW_COLOR = Color.fromRGB(0xFFAA00);
    private static final float HINT_HOLOGRAM_VIEW_RANGE = 0.15f;

    private static final BlockFace[] FLOOR_ROTATIONS = {
            BlockFace.NORTH,
            BlockFace.NORTH_NORTH_EAST,
            BlockFace.NORTH_EAST,
            BlockFace.EAST_NORTH_EAST,
            BlockFace.EAST,
            BlockFace.EAST_SOUTH_EAST,
            BlockFace.SOUTH_EAST,
            BlockFace.SOUTH_SOUTH_EAST,
            BlockFace.SOUTH,
            BlockFace.SOUTH_SOUTH_WEST,
            BlockFace.SOUTH_WEST,
            BlockFace.WEST_SOUTH_WEST,
            BlockFace.WEST,
            BlockFace.WEST_NORTH_WEST,
            BlockFace.NORTH_WEST,
            BlockFace.NORTH_NORTH_WEST
    };

    private static final BlockFace[] HORIZONTAL_FACES = {
            BlockFace.NORTH,
            BlockFace.SOUTH,
            BlockFace.EAST,
            BlockFace.WEST
    };

    private final survival plugin;
    private final File dataFile;
    private final FileConfiguration dataConfig;
    private final File pointsFile;
    private final FileConfiguration pointsConfig;

    private final Map<SkullLocation, SkullEntry> skullLocations = new LinkedHashMap<>();
    private final Set<UUID> activeViewers = new HashSet<>();
    private final Map<SkullLocation, VisualizerNodes> visualizerEntities = new HashMap<>();

    private SkullLocation activeSkullLocation;
    private long nextRerollTime;
    private final Set<UUID> foundToday = new HashSet<>();
    private final Map<UUID, Integer> rewardPoints = new HashMap<>();

    private BukkitTask dailyRollTask;
    private BukkitTask ambientSoundTask;

    public SkullFinderManager(survival plugin) {
        this.plugin = plugin;
        if (!plugin.getDataFolder().exists()) {
            plugin.getDataFolder().mkdirs();
        }
        this.dataFile = ensureFile("skullfinder.yml");
        this.dataConfig = YamlConfiguration.loadConfiguration(dataFile);
        this.pointsFile = ensureFile("skullfinder_players.yml");
        this.pointsConfig = YamlConfiguration.loadConfiguration(pointsFile);

        loadLocationsAndDailyState();
        loadPoints();

        if (activeSkullLocation == null
                || !skullLocations.containsKey(activeSkullLocation)
                || System.currentTimeMillis() >= nextRerollTime) {
            rollNewDailySkull(false);
        } else {
            placePhysicalSkull(activeSkullLocation);
        }

        startTasks();
    }

    private File ensureFile(String fileName) {
        File file = new File(plugin.getDataFolder(), fileName);
        if (!file.exists()) {
            try {
                file.createNewFile();
            } catch (IOException e) {
                plugin.getLogger().severe("Failed to create " + fileName + ": " + e.getMessage());
            }
        }
        return file;
    }

    private void startTasks() {
        this.dailyRollTask = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (System.currentTimeMillis() >= nextRerollTime && !skullLocations.isEmpty()) {
                rollNewDailySkull(true);
            }
        }, 20L * 60, 20L * 60);

        this.ambientSoundTask = Bukkit.getScheduler().runTaskTimer(plugin, this::playAmbientSkullSound, 60L, 60L);
    }

    private void playAmbientSkullSound() {
        if (activeSkullLocation == null) {
            return;
        }
        World world = Bukkit.getWorld(activeSkullLocation.worldName());
        if (world == null) {
            return;
        }
        Location center = new Location(
                world,
                activeSkullLocation.x() + 0.5,
                activeSkullLocation.y() + 0.5,
                activeSkullLocation.z() + 0.5
        );
        for (Player player : world.getPlayers()) {
            if (!foundToday.contains(player.getUniqueId())
                    && player.getLocation().distanceSquared(center) <= AMBIENT_SOUND_RADIUS_SQ) {
                player.playSound(center, Sound.BLOCK_AMETHYST_BLOCK_CHIME, SoundCategory.BLOCKS, 0.4f, 0.85f);
            }
        }
    }

    /**
     * Rolls a new daily skull location, clears the previous physical skull, places the new one,
     * resets the daily found list, and optionally broadcasts to the server.
     */
    public boolean rollNewDailySkull(boolean broadcast) {
        SkullLocation previous = this.activeSkullLocation;

        if (skullLocations.isEmpty()) {
            this.activeSkullLocation = null;
            this.foundToday.clear();
            this.nextRerollTime = getNextMidnightMillis();
            if (previous != null) {
                clearPhysicalSkull(previous);
            }
            saveLocationsAndDailyState();
            refreshVisualizerGlowColors();
            return false;
        }

        List<SkullLocation> candidates = new ArrayList<>(skullLocations.keySet());
        if (candidates.size() > 1 && previous != null) {
            candidates.remove(previous);
        }

        SkullLocation chosen = candidates.get(ThreadLocalRandom.current().nextInt(candidates.size()));
        this.activeSkullLocation = chosen;
        this.foundToday.clear();
        this.nextRerollTime = getNextMidnightMillis();

        if (previous != null && !previous.equals(chosen)) {
            clearPhysicalSkull(previous);
        }
        placePhysicalSkull(chosen);
        saveLocationsAndDailyState();
        refreshVisualizerGlowColors();

        if (broadcast) {
            Bukkit.broadcast(toMM("<white>Päivän uusi kallo on arvottu! Katso vihje komennolla <#85FF00>/skullfinder</#85FF00>.</white>"));
        }

        return true;
    }

    /**
     * Resolves the block next to or above the block face the player is looking at
     * and saves it as a skull location with an optional hint.
     */
    public SetResult setLocationLookingAt(Player player, String hint) {
        Location eye = player.getEyeLocation();
        RayTraceResult result = player.getWorld().rayTraceBlocks(
                eye,
                eye.getDirection(),
                MAX_TARGET_DISTANCE,
                FluidCollisionMode.NEVER,
                true
        );

        if (result == null || result.getHitBlock() == null || result.getHitBlockFace() == null) {
            return SetResult.noBlockInSight();
        }

        Block hitBlock = result.getHitBlock();
        BlockFace hitFace = result.getHitBlockFace();
        Block targetBlock = hitBlock.getRelative(hitFace);
        SkullLocation location = SkullLocation.fromBlock(targetBlock);

        if (skullLocations.containsKey(location)) {
            return SetResult.alreadyExists(location);
        }

        String normalizedHint = normalizeHint(hint);
        skullLocations.put(location, new SkullEntry(normalizedHint, hitFace));
        saveLocationsAndDailyState();

        if (activeSkullLocation == null) {
            rollNewDailySkull(false);
        }

        if (!activeViewers.isEmpty()) {
            showLocationToViewers(location);
        }

        return SetResult.added(location, normalizedHint);
    }

    /**
     * Finds and removes the skull location the player is looking at.
     */
    public RemoveResult removeLocationLookingAt(Player player) {
        SkullLocation bestMatch = findLocationLookingAt(player);
        if (bestMatch == null) {
            return RemoveResult.notFound();
        }

        boolean wasActive = bestMatch.equals(activeSkullLocation);
        skullLocations.remove(bestMatch);
        removeVisualizerEntity(bestMatch);

        if (wasActive) {
            this.activeSkullLocation = null;
            clearPhysicalSkull(bestMatch);
            rollNewDailySkull(false);
        } else {
            saveLocationsAndDailyState();
        }

        return RemoveResult.removed(bestMatch);
    }

    /**
     * Gets or updates the hint for the skull location the player is looking at.
     * Pass {@code null} for {@code newHint} to inspect the current hint without changing it.
     */
    public HintResult handleHintLookingAt(Player player, String newHint) {
        SkullLocation target = findLocationLookingAt(player);
        if (target == null) {
            return HintResult.notFound();
        }

        SkullEntry existing = skullLocations.get(target);
        String currentHint = existing != null ? existing.hint() : "";

        if (newHint == null) {
            return HintResult.viewed(target, currentHint);
        }

        String normalizedHint = normalizeHint(newHint);
        skullLocations.put(target, new SkullEntry(normalizedHint, existing != null ? existing.face() : null));
        saveLocationsAndDailyState();

        VisualizerNodes nodes = visualizerEntities.get(target);
        if (nodes != null && nodes.hintText() != null && nodes.hintText().isValid()) {
            nodes.hintText().text(formatVisualizerHint(normalizedHint));
        }

        return HintResult.updated(target, normalizedHint);
    }

    /**
     * Toggles the glowing visualizer on or off for the given player.
     *
     * @return true if the visualizer is now enabled for the player, false if disabled
     */
    public boolean toggleVisualizer(Player player) {
        UUID uuid = player.getUniqueId();
        if (activeViewers.remove(uuid)) {
            if (activeViewers.isEmpty()) {
                clearAllVisualizerEntities();
            } else {
                for (VisualizerNodes nodes : visualizerEntities.values()) {
                    hideNodesFromPlayer(player, nodes);
                }
            }
            return false;
        }

        activeViewers.add(uuid);
        for (SkullLocation loc : skullLocations.keySet()) {
            VisualizerNodes nodes = ensureDisplaySpawned(loc);
            if (nodes != null) {
                showNodesToPlayer(player, nodes);
            }
        }
        return true;
    }

    public int getLocationCount() {
        return skullLocations.size();
    }

    public Map<SkullLocation, SkullEntry> getSkullLocations() {
        return Collections.unmodifiableMap(skullLocations);
    }

    public SkullLocation getActiveSkullLocation() {
        return activeSkullLocation;
    }

    public String getActiveSkullHint() {
        if (activeSkullLocation == null) {
            return "";
        }
        SkullEntry entry = skullLocations.get(activeSkullLocation);
        return entry != null ? entry.hint() : "";
    }

    public boolean hasFoundToday(UUID playerId) {
        return foundToday.contains(playerId);
    }

    public int getRewardPoints(UUID playerId) {
        return rewardPoints.getOrDefault(playerId, 0);
    }

    public void addRewardPoints(UUID playerId, int amount) {
        if (amount <= 0) {
            return;
        }
        rewardPoints.put(playerId, getRewardPoints(playerId) + amount);
        savePoints();
    }

    public boolean spendRewardPoints(UUID playerId, int amount) {
        if (amount <= 0) {
            return false;
        }
        int current = getRewardPoints(playerId);
        if (current < amount) {
            return false;
        }
        rewardPoints.put(playerId, current - amount);
        savePoints();
        return true;
    }

    public void setRewardPoints(UUID playerId, int amount) {
        rewardPoints.put(playerId, Math.max(0, amount));
        savePoints();
    }

    public void cleanup() {
        if (dailyRollTask != null) {
            dailyRollTask.cancel();
            dailyRollTask = null;
        }
        if (ambientSoundTask != null) {
            ambientSoundTask.cancel();
            ambientSoundTask = null;
        }
        clearAllVisualizerEntities();
        activeViewers.clear();
        saveLocationsAndDailyState();
        savePoints();
    }

    @EventHandler
    public void onPlayerInteract(PlayerInteractEvent event) {
        if (activeSkullLocation == null || event.getClickedBlock() == null) {
            return;
        }
        Action action = event.getAction();
        if (action != Action.RIGHT_CLICK_BLOCK && action != Action.LEFT_CLICK_BLOCK) {
            return;
        }
        if (!isActiveSkullBlock(event.getClickedBlock())) {
            return;
        }

        event.setCancelled(true);
        if (action == Action.RIGHT_CLICK_BLOCK && event.getHand() != EquipmentSlot.HAND) {
            return;
        }

        handleSkullClaim(event.getPlayer());
    }

    private void handleSkullClaim(Player player) {
        UUID uuid = player.getUniqueId();
        if (foundToday.contains(uuid)) {
            player.sendMessage(toMM(
                    "<white>Olet jo löytänyt päivän kallon! Tule huomenna uudestaan. Palkintopisteesi: <#85FF00>"
                            + getRewardPoints(uuid) + "</#85FF00>.</white>"
            ));
            return;
        }

        foundToday.add(uuid);
        addRewardPoints(uuid, 1);
        saveLocationsAndDailyState();

        int total = getRewardPoints(uuid);
        Location center = new Location(
                player.getWorld(),
                activeSkullLocation.x() + 0.5,
                activeSkullLocation.y() + 0.5,
                activeSkullLocation.z() + 0.5
        );
        player.playSound(center, Sound.ENTITY_PLAYER_LEVELUP, SoundCategory.PLAYERS, 0.8f, 1.4f);
        player.spawnParticle(Particle.HAPPY_VILLAGER, center, 15, 0.35, 0.35, 0.35, 0.05);
        player.sendMessage(toMM(
                "<white>Löysit päivän kallon! Sait <#85FF00>+1</#85FF00> palkintopisteen <gray>(Yhteensä: <#85FF00>" + total + "</#85FF00>)</gray>.</white>"
        ));
    }

    @EventHandler(ignoreCancelled = true)
    public void onBlockBreak(BlockBreakEvent event) {
        if (isActiveSkullBlock(event.getBlock())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onBlockFromTo(BlockFromToEvent event) {
        if (isActiveSkullBlock(event.getToBlock())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent event) {
        event.blockList().removeIf(this::isActiveSkullBlock);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent event) {
        event.blockList().removeIf(this::isActiveSkullBlock);
    }

    @EventHandler(ignoreCancelled = true)
    public void onPistonExtend(BlockPistonExtendEvent event) {
        if (event.getBlocks().stream().anyMatch(this::isActiveSkullBlock)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onPistonRetract(BlockPistonRetractEvent event) {
        if (event.getBlocks().stream().anyMatch(this::isActiveSkullBlock)) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onChunkLoad(ChunkLoadEvent event) {
        String worldName = event.getWorld().getName();
        int chunkX = event.getChunk().getX();
        int chunkZ = event.getChunk().getZ();

        if (activeSkullLocation != null
                && activeSkullLocation.worldName().equals(worldName)
                && (activeSkullLocation.x() >> 4) == chunkX
                && (activeSkullLocation.z() >> 4) == chunkZ) {
            applySkullBlock(event.getWorld(), activeSkullLocation);
        }

        if (activeViewers.isEmpty()) {
            return;
        }

        for (SkullLocation loc : skullLocations.keySet()) {
            if (loc.worldName().equals(worldName)
                    && (loc.x() >> 4) == chunkX
                    && (loc.z() >> 4) == chunkZ) {
                showLocationToViewers(loc);
            }
        }
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        if (activeViewers.remove(event.getPlayer().getUniqueId()) && activeViewers.isEmpty()) {
            clearAllVisualizerEntities();
        }
    }

    private boolean isActiveSkullBlock(Block block) {
        return activeSkullLocation != null && SkullLocation.fromBlock(block).equals(activeSkullLocation);
    }

    private void placePhysicalSkull(SkullLocation loc) {
        World world = Bukkit.getWorld(loc.worldName());
        if (world == null) {
            return;
        }
        if (world.isChunkLoaded(loc.x() >> 4, loc.z() >> 4)) {
            applySkullBlock(world, loc);
        } else {
            world.getChunkAtAsync(loc.x() >> 4, loc.z() >> 4).thenAccept(chunk -> {
                if (loc.equals(activeSkullLocation)) {
                    applySkullBlock(world, loc);
                }
            });
        }
    }

    private void applySkullBlock(World world, SkullLocation loc) {
        Block block = world.getBlockAt(loc.x(), loc.y(), loc.z());
        if (block.getType() == Material.SKELETON_SKULL || block.getType() == Material.SKELETON_WALL_SKULL) {
            return;
        }

        SkullEntry entry = skullLocations.get(loc);
        BlockFace face = entry != null ? entry.face() : null;

        if (isHorizontalFace(face) && block.getRelative(face.getOppositeFace()).getType().isSolid()) {
            Directional wallData = (Directional) Material.SKELETON_WALL_SKULL.createBlockData();
            wallData.setFacing(face);
            block.setBlockData(wallData, false);
            return;
        }

        if (face == null && !block.getRelative(BlockFace.DOWN).getType().isSolid()) {
            for (BlockFace dir : HORIZONTAL_FACES) {
                if (block.getRelative(dir.getOppositeFace()).getType().isSolid()) {
                    Directional wallData = (Directional) Material.SKELETON_WALL_SKULL.createBlockData();
                    wallData.setFacing(dir);
                    block.setBlockData(wallData, false);
                    return;
                }
            }
        }

        Rotatable floorData = (Rotatable) Material.SKELETON_SKULL.createBlockData();
        floorData.setRotation(FLOOR_ROTATIONS[ThreadLocalRandom.current().nextInt(FLOOR_ROTATIONS.length)]);
        block.setBlockData(floorData, false);
    }

    private void clearPhysicalSkull(SkullLocation loc) {
        World world = Bukkit.getWorld(loc.worldName());
        if (world == null) {
            return;
        }
        Runnable clearAction = () -> {
            if (loc.equals(activeSkullLocation)) {
                return;
            }
            Block block = world.getBlockAt(loc.x(), loc.y(), loc.z());
            if (block.getType() == Material.SKELETON_SKULL || block.getType() == Material.SKELETON_WALL_SKULL) {
                block.setType(Material.AIR, false);
            }
        };
        if (world.isChunkLoaded(loc.x() >> 4, loc.z() >> 4)) {
            clearAction.run();
        } else {
            world.getChunkAtAsync(loc.x() >> 4, loc.z() >> 4).thenAccept(chunk -> clearAction.run());
        }
    }

    private boolean isHorizontalFace(BlockFace face) {
        return face == BlockFace.NORTH
                || face == BlockFace.SOUTH
                || face == BlockFace.EAST
                || face == BlockFace.WEST;
    }

    private long getNextMidnightMillis() {
        try {
            ZoneId helsinki = ZoneId.of("Europe/Helsinki");
            ZonedDateTime now = ZonedDateTime.now(helsinki);
            ZonedDateTime nextMidnight = now.toLocalDate().plusDays(1).atStartOfDay(helsinki);
            return nextMidnight.toInstant().toEpochMilli();
        } catch (Exception e) {
            return System.currentTimeMillis() + 86_400_000L;
        }
    }

    private SkullLocation findLocationLookingAt(Player player) {
        Location eye = player.getEyeLocation();
        Vector start = eye.toVector();
        Vector direction = eye.getDirection();
        String worldName = player.getWorld().getName();

        RayTraceResult blockRay = player.getWorld().rayTraceBlocks(
                eye,
                direction,
                MAX_TARGET_DISTANCE,
                FluidCollisionMode.NEVER,
                true
        );
        double maxCheckDistance = blockRay != null
                ? blockRay.getHitPosition().distance(start)
                : MAX_TARGET_DISTANCE;

        SkullLocation bestMatch = null;
        double closestDistance = Double.MAX_VALUE;

        // Check ray intersection against saved skull block bounds so admins can target
        // floating or wall-adjacent locations even when looking straight at a visualizer.
        for (SkullLocation loc : skullLocations.keySet()) {
            if (!loc.worldName().equals(worldName)) {
                continue;
            }
            BoundingBox box = BoundingBox.of(
                    new Vector(loc.x(), loc.y(), loc.z()),
                    new Vector(loc.x() + 1.0, loc.y() + 1.0, loc.z() + 1.0)
            );
            RayTraceResult boxHit = box.rayTrace(start, direction, maxCheckDistance + 0.01);
            if (boxHit != null) {
                double distance = boxHit.getHitPosition().distance(start);
                if (distance > 0.05 && distance < closestDistance) {
                    closestDistance = distance;
                    bestMatch = loc;
                }
            }
        }

        if (bestMatch == null && blockRay != null && blockRay.getHitBlock() != null) {
            SkullLocation directHit = SkullLocation.fromBlock(blockRay.getHitBlock());
            if (skullLocations.containsKey(directHit)) {
                bestMatch = directHit;
            } else if (blockRay.getHitBlockFace() != null) {
                SkullLocation relativeHit = SkullLocation.fromBlock(
                        blockRay.getHitBlock().getRelative(blockRay.getHitBlockFace())
                );
                if (skullLocations.containsKey(relativeHit)) {
                    bestMatch = relativeHit;
                }
            }
        }

        return bestMatch;
    }

    private void showLocationToViewers(SkullLocation loc) {
        VisualizerNodes nodes = ensureDisplaySpawned(loc);
        if (nodes == null) {
            return;
        }
        for (UUID viewerId : activeViewers) {
            Player viewer = Bukkit.getPlayer(viewerId);
            if (viewer != null && viewer.isOnline()) {
                showNodesToPlayer(viewer, nodes);
            }
        }
    }

    private VisualizerNodes ensureDisplaySpawned(SkullLocation loc) {
        VisualizerNodes existing = visualizerEntities.get(loc);
        if (existing != null && existing.isValid()) {
            return existing;
        }
        if (existing != null) {
            existing.remove();
            visualizerEntities.remove(loc);
        }

        World world = Bukkit.getWorld(loc.worldName());
        if (world == null || !world.isChunkLoaded(loc.x() >> 4, loc.z() >> 4)) {
            return null;
        }

        Location skullSpawnLoc = new Location(world, loc.x() + 0.5, loc.y() + 0.5, loc.z() + 0.5);
        ItemDisplay skull = world.spawn(skullSpawnLoc, ItemDisplay.class, entity -> {
            entity.setItemStack(new ItemStack(Material.SKELETON_SKULL));
            entity.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
            entity.setGlowing(true);
            entity.setGlowColorOverride(getGlowColor(loc));
            entity.setPersistent(false);
            entity.setVisibleByDefault(false);
            entity.setViewRange(2.0f);
        });

        Location textSpawnLoc = new Location(world, loc.x() + 0.5, loc.y() + 1.15, loc.z() + 0.5);
        SkullEntry entry = skullLocations.get(loc);
        String hint = entry != null ? entry.hint() : "";
        TextDisplay hintText = world.spawn(textSpawnLoc, TextDisplay.class, entity -> {
            entity.text(formatVisualizerHint(hint));
            entity.setBillboard(Display.Billboard.CENTER);
            entity.setSeeThrough(true);
            entity.setShadowed(true);
            entity.setPersistent(false);
            entity.setVisibleByDefault(false);
            entity.setViewRange(HINT_HOLOGRAM_VIEW_RANGE);
        });

        VisualizerNodes nodes = new VisualizerNodes(skull, hintText);
        visualizerEntities.put(loc, nodes);
        return nodes;
    }

    private Color getGlowColor(SkullLocation loc) {
        return loc.equals(activeSkullLocation) ? ACTIVE_GLOW_COLOR : VISUALIZER_GLOW_COLOR;
    }

    private void refreshVisualizerGlowColors() {
        for (Map.Entry<SkullLocation, VisualizerNodes> entry : visualizerEntities.entrySet()) {
            VisualizerNodes nodes = entry.getValue();
            if (nodes != null && nodes.skull() != null && nodes.skull().isValid()) {
                nodes.skull().setGlowColorOverride(getGlowColor(entry.getKey()));
            }
        }
    }

    private void showNodesToPlayer(Player player, VisualizerNodes nodes) {
        if (nodes.skull() != null && nodes.skull().isValid()) {
            player.showEntity(plugin, nodes.skull());
        }
        if (nodes.hintText() != null && nodes.hintText().isValid()) {
            player.showEntity(plugin, nodes.hintText());
        }
    }

    private void hideNodesFromPlayer(Player player, VisualizerNodes nodes) {
        if (nodes.skull() != null && nodes.skull().isValid()) {
            player.hideEntity(plugin, nodes.skull());
        }
        if (nodes.hintText() != null && nodes.hintText().isValid()) {
            player.hideEntity(plugin, nodes.hintText());
        }
    }

    private void removeVisualizerEntity(SkullLocation loc) {
        VisualizerNodes nodes = visualizerEntities.remove(loc);
        if (nodes != null) {
            nodes.remove();
        }
    }

    private void clearAllVisualizerEntities() {
        for (VisualizerNodes nodes : visualizerEntities.values()) {
            if (nodes != null) {
                nodes.remove();
            }
        }
        visualizerEntities.clear();
    }

    private Component formatVisualizerHint(String hint) {
        if (hint == null || hint.isEmpty()) {
            return Component.text("Ei vihjettä", NamedTextColor.GRAY, TextDecoration.ITALIC);
        }
        return Component.text(hint, TextColor.color(0x85FF00));
    }

    private String normalizeHint(String hint) {
        return hint == null ? "" : hint.trim();
    }

    private void loadLocationsAndDailyState() {
        skullLocations.clear();
        List<Map<?, ?>> rawList = dataConfig.getMapList("locations");
        for (Map<?, ?> entry : rawList) {
            SkullLocation loc = parseLocationMap(entry);
            if (loc != null) {
                Object hintObj = entry.get("hint");
                Object faceObj = entry.get("face");
                String hint = hintObj instanceof String s ? normalizeHint(s) : "";
                BlockFace face = parseBlockFace(faceObj);
                skullLocations.put(loc, new SkullEntry(hint, face));
            }
        }

        ConfigurationSection activeSec = dataConfig.getConfigurationSection("daily.active");
        if (activeSec != null) {
            this.activeSkullLocation = parseLocationSection(activeSec);
        } else {
            this.activeSkullLocation = null;
        }

        this.nextRerollTime = dataConfig.getLong("daily.next-reroll-time", 0L);

        foundToday.clear();
        for (String uuidStr : dataConfig.getStringList("daily.found")) {
            try {
                foundToday.add(UUID.fromString(uuidStr));
            } catch (IllegalArgumentException ignored) {
            }
        }
    }

    private SkullLocation parseLocationMap(Map<?, ?> entry) {
        Object worldObj = entry.get("world");
        Object xObj = entry.get("x");
        Object yObj = entry.get("y");
        Object zObj = entry.get("z");

        if (worldObj instanceof String worldName
                && xObj instanceof Number xNum
                && yObj instanceof Number yNum
                && zObj instanceof Number zNum) {
            return new SkullLocation(worldName, xNum.intValue(), yNum.intValue(), zNum.intValue());
        }
        return null;
    }

    private SkullLocation parseLocationSection(ConfigurationSection section) {
        String worldName = section.getString("world");
        if (worldName == null || !section.contains("x") || !section.contains("y") || !section.contains("z")) {
            return null;
        }
        return new SkullLocation(worldName, section.getInt("x"), section.getInt("y"), section.getInt("z"));
    }

    private BlockFace parseBlockFace(Object faceObj) {
        if (faceObj instanceof String faceName && !faceName.isEmpty()) {
            try {
                return BlockFace.valueOf(faceName);
            } catch (IllegalArgumentException ignored) {
            }
        }
        return null;
    }

    private void saveLocationsAndDailyState() {
        List<Map<String, Object>> serialized = new ArrayList<>(skullLocations.size());
        for (Map.Entry<SkullLocation, SkullEntry> mapEntry : skullLocations.entrySet()) {
            SkullLocation loc = mapEntry.getKey();
            SkullEntry skullEntry = mapEntry.getValue();
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("world", loc.worldName());
            entry.put("x", loc.x());
            entry.put("y", loc.y());
            entry.put("z", loc.z());
            entry.put("hint", skullEntry.hint() == null ? "" : skullEntry.hint());
            if (skullEntry.face() != null) {
                entry.put("face", skullEntry.face().name());
            }
            serialized.add(entry);
        }
        dataConfig.set("locations", serialized);

        if (activeSkullLocation != null) {
            dataConfig.set("daily.active.world", activeSkullLocation.worldName());
            dataConfig.set("daily.active.x", activeSkullLocation.x());
            dataConfig.set("daily.active.y", activeSkullLocation.y());
            dataConfig.set("daily.active.z", activeSkullLocation.z());
        } else {
            dataConfig.set("daily.active", null);
        }
        dataConfig.set("daily.next-reroll-time", nextRerollTime);

        List<String> foundList = new ArrayList<>(foundToday.size());
        for (UUID uuid : foundToday) {
            foundList.add(uuid.toString());
        }
        dataConfig.set("daily.found", foundList);

        try {
            dataConfig.save(dataFile);
        } catch (IOException e) {
            plugin.getLogger().severe("Failed to save skullfinder.yml: " + e.getMessage());
        }
    }

    private void loadPoints() {
        rewardPoints.clear();
        ConfigurationSection section = pointsConfig.getConfigurationSection("points");
        if (section == null) {
            return;
        }
        for (String key : section.getKeys(false)) {
            try {
                UUID uuid = UUID.fromString(key);
                int pts = section.getInt(key, 0);
                if (pts > 0) {
                    rewardPoints.put(uuid, pts);
                }
            } catch (IllegalArgumentException ignored) {
            }
        }
    }

    private void savePoints() {
        pointsConfig.set("points", null);
        for (Map.Entry<UUID, Integer> entry : rewardPoints.entrySet()) {
            if (entry.getValue() > 0) {
                pointsConfig.set("points." + entry.getKey(), entry.getValue());
            }
        }
        try {
            pointsConfig.save(pointsFile);
        } catch (IOException e) {
            plugin.getLogger().severe("Failed to save skullfinder_players.yml: " + e.getMessage());
        }
    }

    private record VisualizerNodes(ItemDisplay skull, TextDisplay hintText) {
        boolean isValid() {
            return skull != null && skull.isValid() && hintText != null && hintText.isValid();
        }

        void remove() {
            if (skull != null && skull.isValid()) {
                skull.remove();
            }
            if (hintText != null && hintText.isValid()) {
                hintText.remove();
            }
        }
    }

    public record SkullEntry(String hint, BlockFace face) {
    }

    public record SkullLocation(String worldName, int x, int y, int z) {
        public static SkullLocation fromBlock(Block block) {
            return new SkullLocation(
                    block.getWorld().getName(),
                    block.getX(),
                    block.getY(),
                    block.getZ()
            );
        }

        public String format() {
            return worldName + " (" + x + ", " + y + ", " + z + ")";
        }
    }

    public record SetResult(Status status, SkullLocation location, String hint) {
        public enum Status {
            ADDED,
            ALREADY_EXISTS,
            NO_BLOCK_IN_SIGHT
        }

        public static SetResult added(SkullLocation location, String hint) {
            return new SetResult(Status.ADDED, location, hint);
        }

        public static SetResult alreadyExists(SkullLocation location) {
            return new SetResult(Status.ALREADY_EXISTS, location, "");
        }

        public static SetResult noBlockInSight() {
            return new SetResult(Status.NO_BLOCK_IN_SIGHT, null, "");
        }
    }

    public record RemoveResult(Status status, SkullLocation location) {
        public enum Status {
            REMOVED,
            NOT_FOUND
        }

        public static RemoveResult removed(SkullLocation location) {
            return new RemoveResult(Status.REMOVED, location);
        }

        public static RemoveResult notFound() {
            return new RemoveResult(Status.NOT_FOUND, null);
        }
    }

    public record HintResult(Status status, SkullLocation location, String hint) {
        public enum Status {
            VIEWED,
            UPDATED,
            NOT_FOUND
        }

        public static HintResult viewed(SkullLocation location, String hint) {
            return new HintResult(Status.VIEWED, location, hint);
        }

        public static HintResult updated(SkullLocation location, String hint) {
            return new HintResult(Status.UPDATED, location, hint);
        }

        public static HintResult notFound() {
            return new HintResult(Status.NOT_FOUND, null, "");
        }
    }
}
