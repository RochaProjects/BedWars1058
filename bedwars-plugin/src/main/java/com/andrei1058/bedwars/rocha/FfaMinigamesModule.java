package com.andrei1058.bedwars.rocha;

import com.andrei1058.bedwars.BedWars;
import com.andrei1058.bedwars.GameRuleCompat;
import com.andrei1058.bedwars.api.arena.GameState;
import com.andrei1058.bedwars.api.arena.IArena;
import com.andrei1058.bedwars.api.events.gameplay.GameStateChangeEvent;
import com.andrei1058.bedwars.api.events.player.PlayerJoinArenaEvent;
import com.andrei1058.bedwars.api.events.player.PlayerLeaveArenaEvent;
import com.andrei1058.bedwars.api.events.server.ArenaEnableEvent;
import com.andrei1058.bedwars.api.events.server.ArenaRestartEvent;
import com.andrei1058.bedwars.maprestore.internal.InternalAdapter;
import com.andrei1058.bedwars.maprestore.internal.WorldStorage;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.WorldCreator;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.Event;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.potion.PotionEffect;
import org.bukkit.scoreboard.DisplaySlot;
import org.bukkit.scoreboard.Objective;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.logging.Level;
import java.util.stream.Collectors;

final class FfaMinigamesModule implements Listener, AutoCloseable {
    private static final int MAX_SPAWNS_PER_MODE = 10;

    private final JavaPlugin plugin;
    private final File dataFolder;
    private final File configFile;
    private final File kitsFile;
    private final File sessionFile;
    private final Map<String, MiniMode> modes = new LinkedHashMap<>();
    private final Map<String, MiniArena> arenas = new LinkedHashMap<>();
    private final Map<UUID, ActivePlayer> activePlayers = new LinkedHashMap<>();
    private final Map<UUID, SetupPlayer> setupPlayers = new LinkedHashMap<>();
    private final Map<String, Set<UUID>> playersByArena = new LinkedHashMap<>();
    private final Map<String, Set<UUID>> queuedPlayers = new LinkedHashMap<>();
    private final Map<String, BukkitTask> arenaUnloadTasks = new LinkedHashMap<>();
    private final Map<UUID, MiniStats> sessionStats = new LinkedHashMap<>();
    private final Set<UUID> markedPlayers = new LinkedHashSet<>();
    private final Map<UUID, PlayerSnapshot> interruptedSnapshots = new LinkedHashMap<>();
    private YamlConfiguration configuration;
    private YamlConfiguration kits;
    private final List<double[]> sharedSpawns = new ArrayList<>();
    private String worldName;
    private BukkitTask idleUnloadTask;
    private boolean enabled;

    private final QueueTracker queueTracker;

    FfaMinigamesModule(JavaPlugin plugin, QueueTracker queueTracker) {
        this.plugin = plugin;
        this.queueTracker = queueTracker;
        dataFolder = new File(BedWars.getBedWarsDataFolder(), "RochaMinigames");
        configFile = new File(dataFolder, "config.yml");
        kitsFile = new File(dataFolder, "kits.yml");
        sessionFile = new File(dataFolder, "active-ffa.yml");
    }

    void enable() {
        initializeFiles();
        loadConfiguration();
        loadSessionMarkers();
        Bukkit.getPluginManager().registerEvents(this, plugin);
        enabled = true;
        scheduleStartupWorldUnloads();
        scheduleIdleWorldUnload();
    }

    List<MiniMode> getModes() {
        return List.copyOf(modes.values());
    }

    List<MiniArena> getArenas(String modeId) {
        MiniMode mode = modes.get(normalize(modeId));
        if (mode == null) return List.of();
        return mode.arenaIds().stream().map(arenas::get).filter(java.util.Objects::nonNull)
                .collect(Collectors.toList());
    }

    boolean isActive(UUID playerId) {
        return activePlayers.containsKey(playerId);
    }

    boolean isInSetup(UUID playerId) {
        return setupPlayers.containsKey(playerId);
    }

    int sharedSpawnCount() {
        return sharedSpawns.size();
    }

    private DuelMinigamesModule duel;

    void setDuelModule(DuelMinigamesModule duel) {
        this.duel = duel;
    }

    MiniMode getMode(String modeId) {
        return modes.get(normalize(modeId));
    }

    MiniArena getArena(String arenaId) {
        return arenas.get(normalize(arenaId));
    }

    int getPlayingCount(String arenaId) {
        return playersByArena.getOrDefault(normalize(arenaId), Set.of()).size();
    }

    int getQueuedCount(String arenaId) {
        return queuedPlayers.getOrDefault(normalize(arenaId), Set.of()).size();
    }

    int getModePlayingCount(String modeId) {
        return getArenas(modeId).stream().mapToInt(arena -> getPlayingCount(arena.id())).sum();
    }

    int getModeQueuedCount(String modeId) {
        return getArenas(modeId).stream().mapToInt(arena -> getQueuedCount(arena.id())).sum();
    }

    boolean isWorldLoaded() {
        return Bukkit.getWorld(worldName) != null;
    }

    String getWorldName() {
        return worldName;
    }

    boolean join(Player player, String modeId, String arenaId) {
        MiniMode mode = modes.get(normalize(modeId));
        MiniArena arena = arenas.get(normalize(arenaId));
        if (mode == null || arena == null || !mode.arenaIds().contains(arena.id())) {
            player.sendMessage("§cModo ou mapa FFA inválido.");
            return false;
        }
        if (!hasKit(mode.id())) {
            player.sendMessage("§cKit ainda não configurado para " + mode.display() + ".");
            player.sendMessage("§7OP: equipe o kit e use §f/rmg savekit " + mode.id() + "§7.");
            return false;
        }
        if (duel != null && duel.isInDuel(player.getUniqueId())) {
            player.sendMessage("§cVocê está em um duelo; saia dele antes.");
            return false;
        }
        if (activePlayers.containsKey(player.getUniqueId())) {
            if (!leave(player, false, false)) return false;
        }
        if (setupPlayers.containsKey(player.getUniqueId())) {
            if (!leaveSetup(player, false)) return false;
        }

        IArena bedWarsArena = BedWars.getAPI().getArenaUtil().getArenaByPlayer(player);
        if (bedWarsArena != null) {
            bedWarsArena.removePlayer(player, false);
            Bukkit.getScheduler().runTask(plugin, () -> start(player, mode, arena));
            return true;
        }
        return start(player, mode, arena);
    }

    boolean joinMode(Player player, String modeId) {
        MiniMode mode = modes.get(normalize(modeId));
        if (mode == null) {
            player.sendMessage("§cModo FFA inválido: " + modeId);
            return false;
        }
        if (duel != null && duel.isInDuel(player.getUniqueId())) {
            player.sendMessage("§cVocê está em um duelo; saia dele antes.");
            return false;
        }
        MiniArena arena = getArenas(mode.id()).stream()
                .min(Comparator.comparingInt((MiniArena candidate) ->
                                getPlayingCount(candidate.id()) + getQueuedCount(candidate.id()))
                        .thenComparing(MiniArena::id))
                .orElse(null);
        if (arena == null) {
            player.sendMessage("§cNão há mapas disponíveis para " + mode.display() + ".");
            return false;
        }
        return join(player, mode.id(), arena.id());
    }

    boolean leave(Player player, boolean teleportLobby, boolean sendMessage) {
        ActivePlayer active = activePlayers.get(player.getUniqueId());
        if (active == null) return false;
        Location lobby = teleportLobby ? lobbyLocation() : null;
        if (teleportLobby && lobby == null) {
            player.sendMessage("§cO lobby do BedWars não está carregado; sua sessão foi mantida.");
            return false;
        }
        activePlayers.remove(player.getUniqueId());
        if (lobby != null && !player.teleport(lobby)) {
            activePlayers.put(player.getUniqueId(), active);
            player.sendMessage("§cNão foi possível voltar ao lobby; sua sessão foi mantida.");
            return false;
        }

        removeFromArena(active.arenaId(), player.getUniqueId());
        sessionStats.remove(player.getUniqueId());
        active.snapshot().restore(player);
        player.setScoreboard(Bukkit.getScoreboardManager().getMainScoreboard());
        unmarkPlayer(player.getUniqueId());
        if (sendMessage) player.sendMessage("§aVocê saiu do Minigames.");
        scheduleIdleWorldUnload();
        return true;
    }

    boolean leaveSetup(Player player, boolean sendMessage) {
        SetupPlayer setup = setupPlayers.get(player.getUniqueId());
        if (setup == null) return false;
        Location lobby = lobbyLocation();
        if (lobby == null || !player.teleport(lobby)) {
            player.sendMessage("§cNão foi possível voltar ao lobby; sua sessão foi mantida.");
            return false;
        }
        setupPlayers.remove(player.getUniqueId());
        setup.snapshot().restore(player);
        unmarkPlayer(player.getUniqueId());
        if (sendMessage) player.sendMessage("§aVocê saiu do modo de edição.");
        scheduleIdleWorldUnload();
        return true;
    }

    boolean leaveAny(Player player, boolean sendMessage) {
        if (activePlayers.containsKey(player.getUniqueId())) return leave(player, true, sendMessage);
        if (setupPlayers.containsKey(player.getUniqueId())) return leaveSetup(player, sendMessage);
        IArena bedWarsArena = BedWars.getAPI().getArenaUtil().getArenaByPlayer(player);
        if (bedWarsArena != null) {
            bedWarsArena.removePlayer(player, false);
            if (sendMessage) player.sendMessage("§aVocê saiu do Minigames.");
            return true;
        }
        return false;
    }

    boolean leaveForBedWars(Player player) {
        if (activePlayers.containsKey(player.getUniqueId())) return leave(player, true, false);
        if (setupPlayers.containsKey(player.getUniqueId())) return leaveSetup(player, false);
        return true;
    }

    boolean teleportToArena(Player player, String arenaId) {
        MiniArena arena = arenas.get(normalize(arenaId));
        if (arena == null) {
            player.sendMessage("§cMapa FFA não encontrado: " + arenaId);
            return false;
        }
        if (activePlayers.containsKey(player.getUniqueId()) && !leave(player, false, false)) return false;
        if (setupPlayers.containsKey(player.getUniqueId()) && !leaveSetup(player, false)) return false;
        IArena bedWarsArena = BedWars.getAPI().getArenaUtil().getArenaByPlayer(player);
        if (bedWarsArena != null) bedWarsArena.removePlayer(player, false);
        World world = loadWorld();
        if (world == null) {
            player.sendMessage("§cMundo FFA indisponível: " + worldName);
            return false;
        }
        if (!setupPlayers.containsKey(player.getUniqueId())) {
            PlayerSnapshot snapshot = PlayerSnapshot.capture(player);
            if (!markPlayer(player.getUniqueId(), snapshot)) {
                player.sendMessage("§cNão foi possível proteger seus dados; edição cancelada.");
                return false;
            }
            setupPlayers.put(player.getUniqueId(), new SetupPlayer(snapshot));
        }
        if (!player.teleport(arena.center(world))) {
            leaveSetup(player, false);
            player.sendMessage("§cNão foi possível teleportar para o mapa.");
            return false;
        }
        clearForSetup(player);
        player.setGameMode(GameMode.CREATIVE);
        player.sendMessage("§aTeleportado para " + arena.id() + ". Use §f/rmg savekit <modo>§a para salvar um kit.");
        return true;
    }

    boolean saveKit(Player player, String modeId) {
        MiniMode mode = modes.get(normalize(modeId));
        if (mode == null) {
            player.sendMessage("§cModo não encontrado: " + modeId);
            return false;
        }
        PlayerInventory inventory = player.getInventory();
        String path = "kits." + mode.id() + ".";
        kits.set(path + "contents", Arrays.asList(inventory.getContents()));
        kits.set(path + "armor", Arrays.asList(inventory.getArmorContents()));
        kits.set(path + "offhand", getOffhand(inventory));
        try {
            kits.save(kitsFile);
            player.sendMessage("§aKit salvo para " + mode.display() + ".");
            return true;
        } catch (IOException exception) {
            plugin.getLogger().log(Level.SEVERE, "Não foi possível salvar o kit " + mode.id(), exception);
            player.sendMessage("§cFalha ao salvar o kit. Veja o console.");
            return false;
        }
    }

    boolean setSpawn(Player player, String modeId, int index) {
        MiniMode mode = modes.get(normalize(modeId));
        if (mode == null || index < 1 || index > MAX_SPAWNS_PER_MODE) {
            player.sendMessage("§cModo ou número de spawn inválido (use 1–10).");
            return false;
        }
        Location location = player.getLocation();
        String path = "modes." + mode.id() + ".spawns." + index + ".";
        configuration.set(path + "world", location.getWorld().getName());
        configuration.set(path + "x", location.getX());
        configuration.set(path + "y", location.getY());
        configuration.set(path + "z", location.getZ());
        configuration.set(path + "yaw", location.getYaw());
        configuration.set(path + "pitch", location.getPitch());
        try {
            configuration.save(configFile);
            player.sendMessage("§aSpawn " + index + " salvo para " + mode.display() + ".");
            return true;
        } catch (IOException exception) {
            plugin.getLogger().log(Level.SEVERE, "Não foi possível salvar o spawn FFA.", exception);
            player.sendMessage("§cFalha ao salvar o spawn. Veja o console.");
            return false;
        }
    }

    boolean reload(Player player) {
        if (!activePlayers.isEmpty() || !setupPlayers.isEmpty()) {
            player.sendMessage("§cSaia das sessões FFA antes de recarregar a configuração.");
            return false;
        }
        loadConfiguration();
        kits = YamlConfiguration.loadConfiguration(kitsFile);
        player.sendMessage("§aConfiguração FFA recarregada.");
        return true;
    }

    @EventHandler
    public void onArenaEnable(ArenaEnableEvent event) {
        Set<UUID> waiting = queuedPlayers.remove(normalize(event.getArena().getArenaName()));
        Bukkit.getScheduler().runTask(plugin, () -> {
            IArena arena = BedWars.getAPI().getArenaUtil().getArenaByName(event.getArena().getArenaName());
            if (arena == null) return;
            if (waiting != null) {
                for (UUID playerId : waiting) {
                    Player player = Bukkit.getPlayer(playerId);
                    if (player == null || !player.isOnline()) continue;
                    if (!arena.addPlayer(player, false)) {
                        player.sendMessage("§cNão foi possível entrar em " + arena.getDisplayName() + ".");
                    }
                }
            }
            if (arena.getPlayers().isEmpty() && arena.getStatus() == GameState.waiting) {
                scheduleArenaUnload(arena);
            }
        });
    }

    @EventHandler
    public void onArenaRestart(ArenaRestartEvent event) {
        cancelArenaUnload(event.getArenaName());
    }

    @EventHandler
    public void onArenaDisable(com.andrei1058.bedwars.api.events.server.ArenaDisableEvent event) {
        cancelArenaUnload(event.getArenaName());
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onArenaPlayerJoin(PlayerJoinArenaEvent event) {
        if (event.isCancelled()) return;
        UUID playerId = event.getPlayer().getUniqueId();
        if (activePlayers.containsKey(playerId) || setupPlayers.containsKey(playerId)) {
            event.setCancelled(true);
            event.getPlayer().sendMessage("§eSaia do FFA pelo seletor de Minigames antes de entrar no BedWars.");
            return;
        }
        cancelArenaUnload(event.getArena().getArenaName());
    }

    @EventHandler
    public void onArenaPlayerLeave(PlayerLeaveArenaEvent event) {
        String arenaName = event.getArena().getArenaName();
        Bukkit.getScheduler().runTask(plugin, () -> {
            IArena arena = BedWars.getAPI().getArenaUtil().getArenaByName(arenaName);
            if (arena != null && arena.getStatus() == GameState.waiting
                    && arena.getPlayers().isEmpty() && arena.getSpectators().isEmpty()) {
                scheduleArenaUnload(arena);
            }
        });
    }

    @EventHandler
    public void onArenaStateChange(GameStateChangeEvent event) {
        IArena arena = event.getArena();
        if (arena.getStatus() == GameState.waiting && arena.getPlayers().isEmpty()
                && arena.getSpectators().isEmpty()) {
            scheduleArenaUnload(arena);
        } else {
            cancelArenaUnload(arena.getArenaName());
        }
    }

    @EventHandler
    public void onWorldLoad(org.bukkit.event.world.WorldLoadEvent event) {
        if (event.getWorld().getName().equalsIgnoreCase(worldName)) {
            scheduleIdleWorldUnload();
        }
    }

    @EventHandler
    public void onDrop(PlayerDropItemEvent event) {
        if (activePlayers.containsKey(event.getPlayer().getUniqueId())) event.setCancelled(true);
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent event) {
        Player victim = event.getEntity();
        ActivePlayer active = activePlayers.get(victim.getUniqueId());
        if (active == null) return;
        MiniStats victimStats = sessionStats.get(victim.getUniqueId());
        if (victimStats != null) victimStats.deaths++;
        Player killer = victim.getKiller();
        ActivePlayer killerActive = killer == null ? null : activePlayers.get(killer.getUniqueId());
        if (killerActive != null && killerActive.arenaId().equals(active.arenaId())) {
            MiniStats killerStats = sessionStats.get(killer.getUniqueId());
            if (killerStats != null) killerStats.kills++;
        }
        event.getDrops().clear();
        event.setDroppedExp(0);
        event.setKeepInventory(true);
        event.setKeepLevel(false);
    }

    @EventHandler
    public void onDamageByEntity(EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof Player) || !(event.getDamager() instanceof Player)) {
            return;
        }
        Player victim = (Player) event.getEntity();
        Player attacker = (Player) event.getDamager();
        ActivePlayer victimActive = activePlayers.get(victim.getUniqueId());
        ActivePlayer attackerActive = activePlayers.get(attacker.getUniqueId());
        if (victimActive != null || attackerActive != null) {
            if (victimActive == null || attackerActive == null
                    || !victimActive.arenaId().equals(attackerActive.arenaId())) {
                event.setCancelled(true);
            }
        }
    }

    @EventHandler
    public void onDamage(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Player)) return;
        Player player = (Player) event.getEntity();
        ActivePlayer active = activePlayers.get(player.getUniqueId());
        if (active == null) return;
        if (event.getCause() == EntityDamageEvent.DamageCause.VOID) {
            event.setCancelled(true);
            teleportActiveToSpawn(player, active);
        }
    }

    @EventHandler
    public void onMove(PlayerMoveEvent event) {
        ActivePlayer active = activePlayers.get(event.getPlayer().getUniqueId());
        if (active == null || event.getTo() == null) return;
        MiniArena arena = arenas.get(active.arenaId());
        if (arena == null) return;
        Location to = event.getTo();
        if (to.getWorld() == null || !to.getWorld().getName().equalsIgnoreCase(worldName)
                || to.getBlockX() < arena.minX() || to.getBlockX() > arena.maxX()
                || to.getBlockZ() < arena.minZ() || to.getBlockZ() > arena.maxZ()
                || to.getY() <= arena.minY() + 1) {
            event.setCancelled(true);
            teleportActiveToSpawn(event.getPlayer(), active);
        }
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent event) {
        ActivePlayer active = activePlayers.get(event.getPlayer().getUniqueId());
        if (active == null) return;
        Location spawn = spawnFor(active.modeId(), active.arenaId());
        if (spawn != null) event.setRespawnLocation(spawn);
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (activePlayers.containsKey(event.getPlayer().getUniqueId())) {
                prepareForFight(event.getPlayer(), active.modeId());
            }
        });
    }

    @EventHandler
    public void onBlockBreak(BlockBreakEvent event) {
        if (event.getBlock().getWorld().getName().equalsIgnoreCase(worldName)
                && !setupPlayers.containsKey(event.getPlayer().getUniqueId())) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onBlockPlace(BlockPlaceEvent event) {
        if (event.getBlock().getWorld().getName().equalsIgnoreCase(worldName)
                && !setupPlayers.containsKey(event.getPlayer().getUniqueId())) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onInteract(PlayerInteractEvent event) {
        if (event.getClickedBlock() != null
                && event.getClickedBlock().getWorld().getName().equalsIgnoreCase(worldName)
                && !setupPlayers.containsKey(event.getPlayer().getUniqueId())) {
            event.setUseInteractedBlock(Event.Result.DENY);
        }
    }

    @EventHandler
    public void onPlayerChangedWorld(PlayerChangedWorldEvent event) {
        ActivePlayer active = activePlayers.get(event.getPlayer().getUniqueId());
        if (active != null && !event.getPlayer().getWorld().getName().equalsIgnoreCase(worldName)) {
            leave(event.getPlayer(), false, false);
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        UUID playerId = player.getUniqueId();
        ActivePlayer active = activePlayers.get(playerId);
        if (active != null && !leave(player, true, false)) {
            activePlayers.remove(playerId);
            removeFromArena(active.arenaId(), playerId);
            sessionStats.remove(playerId);
            active.snapshot().restore(player);
            player.setScoreboard(Bukkit.getScoreboardManager().getMainScoreboard());
            scheduleIdleWorldUnload();
        } else if (setupPlayers.containsKey(playerId) && !leaveSetup(player, false)) {
            SetupPlayer setup = setupPlayers.remove(playerId);
            if (setup != null) setup.snapshot().restore(player);
            scheduleIdleWorldUnload();
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        UUID playerId = event.getPlayer().getUniqueId();
        if (!markedPlayers.contains(playerId) || activePlayers.containsKey(playerId)) return;
        Bukkit.getScheduler().runTask(plugin, () -> {
            Player player = Bukkit.getPlayer(playerId);
            if (player == null || !player.isOnline() || !markedPlayers.contains(playerId)) return;
            Location lobby = lobbyLocation();
            if (lobby == null || !player.teleport(lobby)) {
                player.sendMessage("§cSua sessão FFA foi recuperada, mas o lobby não está disponível. Tente novamente.");
                return;
            }
            PlayerSnapshot snapshot = interruptedSnapshots.get(playerId);
            if (snapshot == null) {
                clearInterruptedInventory(player);
                plugin.getLogger().warning("Sessão FFA de " + playerId
                        + " não tinha snapshot; itens temporários foram removidos.");
            } else {
                snapshot.restore(player);
            }
            player.setScoreboard(Bukkit.getScoreboardManager().getMainScoreboard());
            unmarkPlayer(playerId);
            player.sendMessage(snapshot == null
                    ? "§eSua sessão FFA anterior foi encerrada; os itens temporários foram removidos."
                    : "§aSua sessão FFA foi recuperada com segurança.");
            scheduleIdleWorldUnload();
        });
    }

    private boolean start(Player player, MiniMode mode, MiniArena arena) {
        if (!player.isOnline()) return false;
        World world = loadWorld();
        if (world == null) {
            player.sendMessage("§cMundo FFA indisponível: " + worldName);
            return false;
        }
        Location spawn = spawnFor(mode.id(), arena.id());
        if (spawn == null) {
            player.sendMessage("§cNão foi possível encontrar um spawn seguro para " + arena.id() + ".");
            return false;
        }
        PlayerSnapshot snapshot = PlayerSnapshot.capture(player);
        if (!markPlayer(player.getUniqueId(), snapshot)) {
            player.sendMessage("§cNão foi possível proteger sua sessão; entrada cancelada.");
            return false;
        }
        ActivePlayer active = new ActivePlayer(mode.id(), arena.id(), snapshot);
        activePlayers.put(player.getUniqueId(), active);
        sessionStats.put(player.getUniqueId(), new MiniStats());
        if (duel != null) duel.leaveQueue(player.getUniqueId());
        playersByArena.computeIfAbsent(arena.id(), ignored -> new LinkedHashSet<>()).add(player.getUniqueId());
        prepareForFight(player, mode.id());
        if (!player.teleport(spawn)) {
            leave(player, false, false);
            player.sendMessage("§cNão foi possível teleportar para o mapa FFA.");
            return false;
        }
        if (player.getGameMode() != GameMode.SURVIVAL) player.setGameMode(GameMode.SURVIVAL);
        if (!player.isOp()) setScoreboard(player, mode, sessionStats.get(player.getUniqueId()));
        player.sendMessage("§aVocê entrou em " + mode.display() + " — " + arena.id() + ". Use §f/rmg sair§a para voltar.");
        announceFfaJoin(player, mode);
        if (queueTracker != null) {
            queueTracker.joined(player, QueueTracker.KIND_FFA, mode.id(), arena.id(),
                    "FFA " + mode.display() + " — " + arena.id());
        }
        return true;
    }

    /**
     * Anuncio global de entrada no FFA: alcanca o survival (AuraEssentials)
     * e o lobby2 do perfil, pulando apenas mundos de partida (interior do
     * perfil). O botao [Entrar] roda /rmg joinmode, que ja faz a ponte
     * survival -> lobby2 automaticamente.
     */
    private void announceFfaJoin(Player player, MiniMode mode) {
        Component join = Component.text("§a[Entrar]")
                .clickEvent(ClickEvent.runCommand("/rmg joinmode " + mode.id()));
        Component message = LegacyComponentSerializer.legacyAmpersand()
                .deserialize("§6⚔ §f" + player.getName() + " §7entrou no FFA §e" + mode.display() + " §8» ")
                .append(join);
        RochaMinigamesModule rocha = BedWars.plugin == null ? null : BedWars.plugin.getRochaMinigamesModule();
        for (Player viewer : Bukkit.getOnlinePlayers()) {
            if (rocha != null && rocha.isProfileInteriorWorld(viewer)) continue;
            ((Audience) viewer).sendMessage(message);
        }
    }

    void prepareForFight(Player player, String modeId) {
        PlayerInventory inventory = player.getInventory();
        inventory.clear();
        inventory.setArmorContents(null);
        setOffhand(inventory, null);
        inventory.setContents(readItemArray("kits." + modeId + ".contents", inventory.getContents().length));
        inventory.setArmorContents(readItemArray("kits." + modeId + ".armor", 4));
        ItemStack offhand = kits.getItemStack("kits." + modeId + ".offhand");
        setOffhand(inventory, offhand == null ? null : offhand.clone());
        player.setItemOnCursor(null);
        for (PotionEffect effect : player.getActivePotionEffects()) player.removePotionEffect(effect.getType());
        player.setGameMode(GameMode.SURVIVAL);
        player.setHealth(Math.min(player.getMaxHealth(), 20.0));
        player.setFoodLevel(20);
        player.setSaturation(20);
        player.setFireTicks(0);
        player.setFallDistance(0);
        player.setNoDamageTicks(100);
        player.setExp(0);
        player.setLevel(0);
        player.setAllowFlight(false);
        player.setFlying(false);
    }

    private void clearForSetup(Player player) {
        player.getInventory().clear();
        player.getInventory().setArmorContents(null);
        setOffhand(player.getInventory(), null);
        player.setItemOnCursor(null);
        player.setFireTicks(0);
        player.setFallDistance(0);
        player.setHealth(Math.min(player.getMaxHealth(), 20.0));
        player.setFoodLevel(20);
        player.setSaturation(20);
        player.updateInventory();
    }

    private void teleportActiveToSpawn(Player player, ActivePlayer active) {
        Location spawn = spawnFor(active.modeId(), active.arenaId());
        if (spawn == null) return;
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (!player.isOnline() || !activePlayers.containsKey(player.getUniqueId())) return;
            player.teleport(spawn);
            prepareForFight(player, active.modeId());
        });
    }

    private Location spawnFor(String modeId, String arenaId) {
        MiniArena arena = arenas.get(normalize(arenaId));
        World world = loadWorld();
        if (arena == null || world == null) return null;
        if (!sharedSpawns.isEmpty()) {
            Location shared = sharedSpawn(arena, world,
                    ThreadLocalRandom.current().nextInt(sharedSpawns.size()));
            if (shared != null) return shared;
        }
        String base = "modes." + modeId + ".spawns.";
        ConfigurationSection spawns = configuration.getConfigurationSection(base);
        if (spawns != null && !spawns.getKeys(false).isEmpty()) {
            List<String> keys = new ArrayList<>(spawns.getKeys(false));
            String key = keys.get(ThreadLocalRandom.current().nextInt(keys.size()));
            Location saved = savedSpawn(base + key + ".", world, arena);
            if (saved != null) return saved;
        }
        Location legacy = savedSpawn("modes." + modeId + ".spawn.", world, arena);
        return legacy == null ? findSafeSpawn(arena, world) : legacy;
    }

    Location sharedSpawn(MiniArena arena, World world, int index) {
        if (sharedSpawns.isEmpty() || arena == null || world == null) return null;
        double[] offset = sharedSpawns.get(Math.floorMod(index, sharedSpawns.size()));
        double x = arena.centerX() + offset[0] + 0.5;
        double y = arena.centerY() + offset[1];
        double z = arena.centerZ() + offset[2] + 0.5;
        int bx = (int) Math.floor(x);
        int bz = (int) Math.floor(z);
        if (bx < arena.minX() || bx > arena.maxX() || bz < arena.minZ() || bz > arena.maxZ()
                || y < arena.minY() || y > arena.maxY()) return null;
        Location location = new Location(world, x, y, z);
        faceLocation(location, arena.center(world));
        return location;
    }

    Location mirroredSharedSpawn(MiniArena arena, World world, Location base) {
        if (arena == null || world == null || base == null) return null;
        double mirrorX = arena.centerX() + 0.5 - (base.getX() - (arena.centerX() + 0.5));
        double mirrorZ = arena.centerZ() + 0.5 - (base.getZ() - (arena.centerZ() + 0.5));
        int bx = (int) Math.floor(mirrorX);
        int bz = (int) Math.floor(mirrorZ);
        if (bx < arena.minX() || bx > arena.maxX() || bz < arena.minZ() || bz > arena.maxZ()
                || base.getY() < arena.minY() || base.getY() > arena.maxY()) return null;
        Location location = new Location(world, mirrorX, base.getY(), mirrorZ);
        faceLocation(location, base);
        return location;
    }

    private void faceLocation(Location location, Location target) {
        double dx = target.getX() - location.getX();
        double dz = target.getZ() - location.getZ();
        location.setYaw((float) Math.toDegrees(Math.atan2(-dx, dz)));
        location.setPitch(0f);
    }

    private Location savedSpawn(String path, World world, MiniArena arena) {
        if (!configuration.isSet(path + "x")) return null;
        String savedWorld = configuration.getString(path + "world", worldName);
        if (savedWorld == null || !savedWorld.equalsIgnoreCase(worldName)) return null;
        double x = configuration.getDouble(path + "x");
        double y = configuration.getDouble(path + "y");
        double z = configuration.getDouble(path + "z");
        if (x < arena.minX() || x > arena.maxX() || z < arena.minZ() || z > arena.maxZ()) return null;
        return new Location(world, x, y, z,
                (float) configuration.getDouble(path + "yaw", 0),
                (float) configuration.getDouble(path + "pitch", 0));
    }

    private Location findSafeSpawn(MiniArena arena, World world) {
        int baseX = arena.centerX();
        int baseZ = arena.centerZ();
        for (int radius = 0; radius <= 24; radius++) {
            for (int dx = -radius; dx <= radius; dx++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != radius) continue;
                    int x = baseX + dx;
                    int z = baseZ + dz;
                    if (x < arena.minX() || x > arena.maxX() || z < arena.minZ() || z > arena.maxZ()) continue;
                    for (int y = arena.maxY(); y >= arena.minY(); y--) {
                        Material floor = world.getBlockAt(x, y, z).getType();
                        Material feet = world.getBlockAt(x, y + 1, z).getType();
                        Material head = world.getBlockAt(x, y + 2, z).getType();
                        if (floor.isSolid() && isAir(feet) && isAir(head)) {
                            return new Location(world, x + 0.5, y + 1.0, z + 0.5);
                        }
                    }
                }
            }
        }
        return arena.center(world).add(0, 3, 0);
    }

    World loadWorld() {
        World world = Bukkit.getWorld(worldName);
        if (world != null) return world;
        File backup = InternalAdapter.backupFolder == null ? null
                : new File(InternalAdapter.backupFolder, worldName + ".zip");
        if (backup != null && backup.isFile() && backup.length() > 0L) {
            // O mundo FFA/duelo volta sempre ao estado padrao a cada carga:
            // depois que esvazia e descarrega (unload-after-seconds), a proxima
            // entrada restaura o backup para nao carregar restos da sessao.
            try {
                InternalAdapter.restoreWorldBackup(backup, worldName);
            } catch (IOException exception) {
                plugin.getLogger().log(Level.SEVERE,
                        "Falha ao restaurar o mundo FFA " + worldName, exception);
                return null;
            }
        }
        File worldFolder = WorldStorage.getExistingWorldFolder(worldName);
        if (!WorldStorage.hasRegionFiles(worldFolder)) {
            if (backup == null || !backup.isFile() || backup.length() == 0L) {
                plugin.getLogger().severe("Mundo FFA sem regiões ou backup válido: " + worldName);
                return null;
            }
            plugin.getLogger().severe("A restauração do mundo FFA não produziu arquivos de região: " + worldName);
            return null;
        }
        world = Bukkit.createWorld(new WorldCreator(worldName));
        if (world == null) {
            plugin.getLogger().severe("Bukkit não conseguiu carregar o mundo FFA " + worldName);
            return null;
        }
        world.setAutoSave(true);
        GameRuleCompat.set(world, "doImmediateRespawn", true);
        scheduleIdleWorldUnload();
        return world;
    }

    private ItemStack[] readItemArray(String path, int size) {
        ItemStack[] result = new ItemStack[size];
        List<?> list = kits.getList(path, List.of());
        for (int i = 0; i < Math.min(size, list.size()); i++) {
            Object value = list.get(i);
            if (value instanceof ItemStack) result[i] = ((ItemStack) value).clone();
        }
        return result;
    }

    private static boolean isAir(Material material) {
        String name = material.name();
        return "AIR".equals(name) || "CAVE_AIR".equals(name) || "VOID_AIR".equals(name);
    }

    private static ItemStack getOffhand(PlayerInventory inventory) {
        try {
            return (ItemStack) inventory.getClass().getMethod("getItemInOffHand").invoke(inventory);
        } catch (NoSuchMethodException ignored) {
            return null;
        } catch (ReflectiveOperationException exception) {
            throw new IllegalStateException("Could not read the player's offhand item.", exception);
        }
    }

    private static void setOffhand(PlayerInventory inventory, ItemStack item) {
        try {
            inventory.getClass().getMethod("setItemInOffHand", ItemStack.class).invoke(inventory, item);
        } catch (NoSuchMethodException ignored) {
            // Legacy servers do not have an offhand slot.
        } catch (ReflectiveOperationException exception) {
            throw new IllegalStateException("Could not update the player's offhand item.", exception);
        }
    }

    boolean hasKit(String modeId) {
        return kits.isList("kits." + modeId + ".contents");
    }

    Location lobbyLocation() {
        String lobbyWorldName = BedWars.config.getLobbyWorldName();
        World lobbyWorld = Bukkit.getWorld(lobbyWorldName);
        Location configured = BedWars.config.getConfigLoc("lobbyLoc");
        if (lobbyWorld == null || configured == null) return null;
        return new Location(lobbyWorld, configured.getX(), configured.getY(), configured.getZ(),
                configured.getYaw(), configured.getPitch());
    }

    private void scheduleArenaUnload(IArena arena) {
        if (!BedWars.isLazyArenaWorldLoadingEnabled() || arena == null) return;
        cancelArenaUnload(arena.getArenaName());
        int seconds = Math.max(1,
                BedWars.config.getYml().getInt("minigames.dynamic-worlds.unload-after-seconds", 20));
        String arenaKey = normalize(arena.getArenaName());
        BukkitTask task = Bukkit.getScheduler().runTaskLater(plugin, () -> {
            arenaUnloadTasks.remove(arenaKey);
            IArena current = BedWars.getAPI().getArenaUtil().getArenaByName(arena.getArenaName());
            if (current != arena || current.getStatus() != GameState.waiting
                    || !current.getPlayers().isEmpty() || !current.getSpectators().isEmpty()
                    || current.getWorld() == null || !current.getWorld().getPlayers().isEmpty()
                    || hasQueuedPlayers(current.getArenaName())) {
                return;
            }
            plugin.getLogger().info("Descarregando arena BedWars ociosa: " + current.getArenaName());
            current.disable();
        }, seconds * 20L);
        arenaUnloadTasks.put(arenaKey, task);
    }

    private void cancelArenaUnload(String arenaName) {
        if (arenaName == null) return;
        BukkitTask task = arenaUnloadTasks.remove(normalize(arenaName));
        if (task != null) task.cancel();
    }

    private boolean hasQueuedPlayers(String arenaName) {
        return !queuedPlayers.getOrDefault(normalize(arenaName), Set.of()).isEmpty();
    }

    private void scheduleIdleWorldUnload() {
        if (!enabled || worldName == null || worldName.isBlank()) return;
        if (idleUnloadTask != null) idleUnloadTask.cancel();
        int seconds = Math.max(1,
                BedWars.config.getYml().getInt("minigames.dynamic-worlds.unload-after-seconds", 20));
        idleUnloadTask = Bukkit.getScheduler().runTaskLater(plugin, () -> {
            idleUnloadTask = null;
            World world = Bukkit.getWorld(worldName);
            if (!enabled || world == null || !activePlayers.isEmpty() || !setupPlayers.isEmpty()
                    || hasQueuedFfaPlayers() || worldName.equalsIgnoreCase(BedWars.config.getLobbyWorldName())) {
                return;
            }
            if (!world.getPlayers().isEmpty()) {
                scheduleIdleWorldUnload();
                return;
            }
            world.save();
            if (!Bukkit.unloadWorld(world, true)) {
                plugin.getLogger().warning("Não foi possível descarregar o mundo FFA ocioso: " + worldName);
                return;
            }
            plugin.getLogger().info("Mundo FFA descarregado após " + seconds + " segundos sem jogadores: " + worldName);
        }, seconds * 20L);
    }

    private boolean hasQueuedFfaPlayers() {
        return queuedPlayers.values().stream().anyMatch(players -> !players.isEmpty());
    }

    private void scheduleStartupWorldUnloads() {
        if (!BedWars.isLazyArenaWorldLoadingEnabled()) return;
        scheduleIdleWorldUnload();
    }

    private void initializeFiles() {
        if (!dataFolder.isDirectory() && !dataFolder.mkdirs()) {
            throw new IllegalStateException("Não foi possível criar a pasta de dados FFA: " + dataFolder);
        }
        File legacyFolder = legacyPluginDataFolder();
        if (!configFile.isFile()) {
            File legacyConfig = new File(legacyFolder, "config.yml");
            if (legacyConfig.isFile()) {
                copyFile(legacyConfig, configFile);
            } else {
                try (InputStream input = plugin.getResource("rocha-minigames.yml")) {
                    if (input == null) throw new IllegalStateException("Recurso rocha-minigames.yml ausente.");
                    Files.copy(input, configFile.toPath(), StandardCopyOption.REPLACE_EXISTING);
                } catch (IOException exception) {
                    throw new IllegalStateException("Não foi possível criar a configuração FFA.", exception);
                }
            }
        }
        if (!kitsFile.isFile()) {
            File legacyKits = new File(legacyFolder, "kits.yml");
            if (legacyKits.isFile()) {
                copyFile(legacyKits, kitsFile);
            } else {
                try {
                    new YamlConfiguration().save(kitsFile);
                } catch (IOException exception) {
                    throw new IllegalStateException("Não foi possível criar kits.yml.", exception);
                }
            }
        }
    }

    private File legacyPluginDataFolder() {
        Plugin oldPlugin = Bukkit.getPluginManager().getPlugin("RochaMinigames");
        if (oldPlugin != null) return oldPlugin.getDataFolder();
        File worldContainer = Bukkit.getWorldContainer();
        File serverRoot = worldContainer == null ? null : worldContainer.getParentFile();
        return serverRoot == null ? new File(plugin.getDataFolder().getParentFile(), "RochaMinigames")
                : new File(serverRoot, "plugins/RochaMinigames");
    }

    private void copyFile(File source, File destination) {
        try {
            Files.copy(source.toPath(), destination.toPath());
            plugin.getLogger().info("Configuração FFA migrada sem remover a origem: " + source.getPath());
        } catch (IOException exception) {
            throw new IllegalStateException("Não foi possível migrar " + source.getPath(), exception);
        }
    }

    private void loadConfiguration() {
        configuration = YamlConfiguration.loadConfiguration(configFile);
        kits = YamlConfiguration.loadConfiguration(kitsFile);
        worldName = configuration.getString("world", "minigames");
        if (worldName == null || worldName.isBlank()) {
            throw new IllegalStateException("O mundo FFA precisa ter um nome configurado.");
        }
        if (worldName.equalsIgnoreCase(BedWars.config.getLobbyWorldName())) {
            throw new IllegalStateException("O mundo FFA não pode ser o lobby BedWars.");
        }
        arenas.clear();
        modes.clear();
        playersByArena.clear();
        queuedPlayers.clear();
        sharedSpawns.clear();
        for (Object point : configuration.getList("shared-spawns", List.of())) {
            if (!(point instanceof List)) continue;
            List<?> coords = (List<?>) point;
            if (coords.size() < 3) continue;
            try {
                sharedSpawns.add(new double[]{
                        Double.parseDouble(String.valueOf(coords.get(0))),
                        Double.parseDouble(String.valueOf(coords.get(1))),
                        Double.parseDouble(String.valueOf(coords.get(2)))});
            } catch (NumberFormatException ignored) {
            }
        }

        ConfigurationSection arenaSection = configuration.getConfigurationSection("arenas");
        if (arenaSection != null) {
            for (String id : arenaSection.getKeys(false)) {
                ConfigurationSection section = arenaSection.getConfigurationSection(id);
                if (section == null) continue;
                List<Integer> min = section.getIntegerList("min");
                List<Integer> max = section.getIntegerList("max");
                List<Integer> center = section.getIntegerList("center");
                if (min.size() < 3 || max.size() < 3 || center.size() < 3
                        || min.get(0) > max.get(0) || min.get(1) > max.get(1) || min.get(2) > max.get(2)) {
                    plugin.getLogger().warning("Arena FFA ignorada por coordenadas inválidas: " + id);
                    continue;
                }
                String normalized = normalize(id);
                arenas.put(normalized, new MiniArena(normalized,
                        section.getString("template", "wild"),
                        section.getString("mode", "ffa"),
                        min.get(0), min.get(1), min.get(2), max.get(0), max.get(1), max.get(2),
                        center.get(0), center.get(1), center.get(2)));
            }
        }

        ConfigurationSection modeSection = configuration.getConfigurationSection("modes");
        if (modeSection != null) {
            for (String id : modeSection.getKeys(false)) {
                ConfigurationSection section = modeSection.getConfigurationSection(id);
                if (section == null) continue;
                List<String> arenaIds = section.getStringList("arenas");
                if (arenaIds.isEmpty()) {
                    String legacyArena = section.getString("arena", "");
                    if (!legacyArena.isBlank()) arenaIds = List.of(legacyArena);
                }
                List<String> validArenas = arenaIds.stream().map(FfaMinigamesModule::normalize)
                        .filter(arenas::containsKey).distinct().collect(Collectors.toList());
                if (validArenas.isEmpty()) {
                    plugin.getLogger().warning("Modo FFA ignorado sem arenas válidas: " + id);
                    continue;
                }
                Material icon = Material.matchMaterial(section.getString("icon", "IRON_SWORD"));
                if (icon == null) icon = Material.IRON_SWORD;
                String modeId = normalize(id);
                modes.put(modeId, new MiniMode(modeId,
                        section.getString("display", id), icon, validArenas));
                for (String arenaId : validArenas) {
                    playersByArena.putIfAbsent(arenaId, new LinkedHashSet<>());
                    queuedPlayers.putIfAbsent(arenaId, new LinkedHashSet<>());
                }
            }
        }
    }

    private void loadSessionMarkers() {
        if (!sessionFile.isFile()) return;
        YamlConfiguration saved = new YamlConfiguration();
        try {
            saved.load(sessionFile);
        } catch (IOException | InvalidConfigurationException exception) {
            throw new IllegalStateException("Não foi possível ler o marcador de sessões FFA; recuperação interrompida.", exception);
        }
        for (String value : saved.getStringList("players")) {
            UUID playerId;
            try {
                playerId = UUID.fromString(value);
            } catch (IllegalArgumentException exception) {
                plugin.getLogger().warning("UUID inválido no marcador de sessão FFA: " + value);
                continue;
            }
            markedPlayers.add(playerId);
            try {
                PlayerSnapshot snapshot = PlayerSnapshot.load(saved, "snapshots." + playerId);
                if (snapshot != null) interruptedSnapshots.put(playerId, snapshot);
            } catch (RuntimeException exception) {
                plugin.getLogger().log(Level.WARNING,
                        "Snapshot inválido para a sessão FFA " + value + "; será usado o fluxo de limpeza segura.",
                        exception);
            }
        }
        if (!markedPlayers.isEmpty()) {
            plugin.getLogger().warning("Há " + markedPlayers.size()
                    + " sessões FFA interrompidas aguardam recuperação no próximo login.");
        }
    }

    private boolean markPlayer(UUID playerId, PlayerSnapshot snapshot) {
        PlayerSnapshot previous = interruptedSnapshots.put(playerId, snapshot);
        boolean wasMarked = markedPlayers.contains(playerId);
        markedPlayers.add(playerId);
        if (saveSessionMarkers()) return true;
        if (!wasMarked) markedPlayers.remove(playerId);
        if (previous == null) interruptedSnapshots.remove(playerId);
        else interruptedSnapshots.put(playerId, previous);
        return false;
    }

    private void unmarkPlayer(UUID playerId) {
        if (!markedPlayers.remove(playerId)) return;
        PlayerSnapshot snapshot = interruptedSnapshots.remove(playerId);
        if (!saveSessionMarkers()) {
            markedPlayers.add(playerId);
            if (snapshot != null) interruptedSnapshots.put(playerId, snapshot);
        }
    }

    private boolean saveSessionMarkers() {
        YamlConfiguration saved = new YamlConfiguration();
        saved.set("players", markedPlayers.stream().map(UUID::toString).collect(Collectors.toList()));
        for (Map.Entry<UUID, PlayerSnapshot> entry : interruptedSnapshots.entrySet()) {
            entry.getValue().save(saved, "snapshots." + entry.getKey());
        }
        try {
            saved.save(sessionFile);
            return true;
        } catch (IOException exception) {
            plugin.getLogger().log(Level.SEVERE, "Não foi possível salvar o marcador de sessões FFA.", exception);
            return false;
        }
    }

    private void clearInterruptedInventory(Player player) {
        player.getInventory().clear();
        player.getInventory().setArmorContents(null);
        setOffhand(player.getInventory(), null);
        player.setItemOnCursor(null);
        player.setExp(0);
        player.setLevel(0);
        player.setFireTicks(0);
        player.updateInventory();
    }

    private void removeFromArena(String arenaId, UUID playerId) {
        Set<UUID> players = playersByArena.get(normalize(arenaId));
        if (players != null) players.remove(playerId);
    }

    private void setScoreboard(Player player, MiniMode mode, MiniStats stats) {
        Scoreboard board = Bukkit.getScoreboardManager().getNewScoreboard();
        Objective objective = board.registerNewObjective("rmg", "dummy");
        objective.setDisplayName("§e§l" + mode.display());
        objective.setDisplaySlot(DisplaySlot.SIDEBAR);
        int score = 7;
        objective.getScore("§7§" + score).setScore(score--);
        objective.getScore("§fModo: §aFFA§" + score).setScore(score--);
        objective.getScore("§fJogando: §a" + getModePlayingCount(mode.id()) + "§" + score).setScore(score--);
        objective.getScore("§fKills: §a" + stats.kills + "§" + score).setScore(score--);
        objective.getScore("§fMortes: §c" + stats.deaths + "§" + score).setScore(score--);
        objective.getScore("§8BedWarsAndMinigames§" + score).setScore(score);
        player.setScoreboard(board);
    }

    static String normalize(String value) {
        return value == null ? "" : value.toLowerCase(Locale.ROOT);
    }

    /** Modo FFA ativo do jogador, ou null se nao estiver em partida FFA. */
    String activeModeId(UUID id) {
        ActivePlayer active = activePlayers.get(id);
        return active == null ? null : active.modeId();
    }

    @Override
    public void close() {
        enabled = false;
        if (idleUnloadTask != null) {
            idleUnloadTask.cancel();
            idleUnloadTask = null;
        }
        for (BukkitTask task : arenaUnloadTasks.values()) task.cancel();
        arenaUnloadTasks.clear();
        for (Player player : new ArrayList<>(Bukkit.getOnlinePlayers())) {
            if (activePlayers.containsKey(player.getUniqueId())) {
                leave(player, true, false);
            } else if (setupPlayers.containsKey(player.getUniqueId())) {
                leaveSetup(player, false);
            }
        }
        org.bukkit.event.HandlerList.unregisterAll(this);
    }

    static final class MiniMode {
        private final String id;
        private final String display;
        private final Material icon;
        private final List<String> arenaIds;

        private MiniMode(String id, String display, Material icon, List<String> arenaIds) {
            this.id = id;
            this.display = display;
            this.icon = icon;
            this.arenaIds = new ArrayList<>(arenaIds);
        }

        String id() { return id; }
        String display() { return display; }
        Material icon() { return icon; }
        List<String> arenaIds() { return arenaIds; }
    }

    static final class MiniArena {
        private final String id;
        private final String template;
        private final String mode;
        private final int minX, minY, minZ, maxX, maxY, maxZ, centerX, centerY, centerZ;

        private MiniArena(String id, String template, String mode, int minX, int minY, int minZ,
                          int maxX, int maxY, int maxZ, int centerX, int centerY, int centerZ) {
            this.id = id;
            this.template = template;
            this.mode = mode;
            this.minX = minX;
            this.minY = minY;
            this.minZ = minZ;
            this.maxX = maxX;
            this.maxY = maxY;
            this.maxZ = maxZ;
            this.centerX = centerX;
            this.centerY = centerY;
            this.centerZ = centerZ;
        }

        String id() { return id; }
        String template() { return template; }
        String mode() { return mode; }
        int minX() { return minX; }
        int minY() { return minY; }
        int minZ() { return minZ; }
        int maxX() { return maxX; }
        int maxY() { return maxY; }
        int maxZ() { return maxZ; }
        int centerX() { return centerX; }
        int centerY() { return centerY; }
        int centerZ() { return centerZ; }

        Location center(World world) {
            return new Location(world, centerX + 0.5, centerY, centerZ + 0.5);
        }
    }

    private static final class ActivePlayer {
        private final String modeId;
        private final String arenaId;
        private final PlayerSnapshot snapshot;

        private ActivePlayer(String modeId, String arenaId, PlayerSnapshot snapshot) {
            this.modeId = modeId;
            this.arenaId = arenaId;
            this.snapshot = snapshot;
        }

        private String modeId() { return modeId; }
        private String arenaId() { return arenaId; }
        private PlayerSnapshot snapshot() { return snapshot; }
    }

    private static final class SetupPlayer {
        private final PlayerSnapshot snapshot;

        private SetupPlayer(PlayerSnapshot snapshot) {
            this.snapshot = snapshot;
        }

        private PlayerSnapshot snapshot() { return snapshot; }
    }

    private static final class MiniStats {
        private int kills;
        private int deaths;
    }

    static final class PlayerSnapshot {
        private final ItemStack[] contents;
        private final ItemStack[] armor;
        private final ItemStack offhand;
        private final ItemStack cursor;
        private final int heldSlot;
        private final int level;
        private final float exp;
        private final double health;
        private final double healthScale;
        private final int food;
        private final float saturation;
        private final GameMode gameMode;
        private final boolean allowFlight;
        private final boolean flying;
        private final List<PotionEffect> effects;

        private PlayerSnapshot(ItemStack[] contents, ItemStack[] armor, ItemStack offhand, ItemStack cursor,
                               int heldSlot, int level, float exp, double health,
                               double healthScale, int food, float saturation,
                               GameMode gameMode, boolean allowFlight, boolean flying,
                               List<PotionEffect> effects) {
            this.contents = contents;
            this.armor = armor;
            this.offhand = offhand;
            this.cursor = cursor;
            this.heldSlot = heldSlot;
            this.level = level;
            this.exp = exp;
            this.health = health;
            this.healthScale = healthScale;
            this.food = food;
            this.saturation = saturation;
            this.gameMode = gameMode;
            this.allowFlight = allowFlight;
            this.flying = flying;
            this.effects = effects;
        }

        static PlayerSnapshot capture(Player player) {
            PlayerInventory inventory = player.getInventory();
            ItemStack offhand = getOffhand(inventory);
            return new PlayerSnapshot(
                    cloneArray(inventory.getContents()),
                    cloneArray(inventory.getArmorContents()),
                    offhand == null ? null : offhand.clone(),
                    player.getItemOnCursor() == null ? null : player.getItemOnCursor().clone(),
                    inventory.getHeldItemSlot(), player.getLevel(), player.getExp(), player.getHealth(),
                    player.getHealthScale(), player.getFoodLevel(), player.getSaturation(),
                    player.getGameMode(), player.getAllowFlight(), player.isFlying(),
                    new ArrayList<>(player.getActivePotionEffects()));
        }

        private void save(YamlConfiguration saved, String path) {
            saved.set(path + ".contents", Arrays.asList(contents));
            saved.set(path + ".armor", Arrays.asList(armor));
            saved.set(path + ".offhand", offhand);
            saved.set(path + ".cursor", cursor);
            saved.set(path + ".held-slot", heldSlot);
            saved.set(path + ".level", level);
            saved.set(path + ".exp", exp);
            saved.set(path + ".health", health);
            saved.set(path + ".health-scale", healthScale);
            saved.set(path + ".food", food);
            saved.set(path + ".saturation", saturation);
            saved.set(path + ".game-mode", gameMode.name());
            saved.set(path + ".allow-flight", allowFlight);
            saved.set(path + ".flying", flying);
            saved.set(path + ".effects", effects);
        }

        private static PlayerSnapshot load(YamlConfiguration saved, String path) {
            if (!saved.isSet(path + ".contents")) return null;
            List<?> contentsList = saved.getList(path + ".contents", List.of());
            List<?> armorList = saved.getList(path + ".armor", List.of());
            ItemStack[] contents = readItems(contentsList);
            ItemStack[] armor = readItems(armorList);
            ItemStack offhand = saved.getItemStack(path + ".offhand");
            List<PotionEffect> effects = new ArrayList<>();
            for (Object effect : saved.getList(path + ".effects", List.of())) {
                if (!(effect instanceof PotionEffect)) {
                    throw new IllegalArgumentException("Invalid potion effect in persisted player snapshot.");
                }
                effects.add((PotionEffect) effect);
            }
            String gameModeName = saved.getString(path + ".game-mode", GameMode.SURVIVAL.name());
            GameMode gameMode = GameMode.valueOf(gameModeName);
            return new PlayerSnapshot(contents, armor, offhand, saved.getItemStack(path + ".cursor"),
                    saved.getInt(path + ".held-slot"),
                    saved.getInt(path + ".level"),
                    (float) saved.getDouble(path + ".exp"),
                    saved.getDouble(path + ".health", 20.0),
                    saved.getDouble(path + ".health-scale", 20.0),
                    saved.getInt(path + ".food", 20),
                    (float) saved.getDouble(path + ".saturation", 20.0),
                    gameMode,
                    saved.getBoolean(path + ".allow-flight"),
                    saved.getBoolean(path + ".flying"),
                    effects);
        }

        private static ItemStack[] readItems(List<?> values) {
            ItemStack[] items = new ItemStack[values.size()];
            for (int index = 0; index < values.size(); index++) {
                Object value = values.get(index);
                if (value == null) continue;
                if (!(value instanceof ItemStack)) {
                    throw new IllegalArgumentException("Invalid item in persisted player snapshot.");
                }
                items[index] = ((ItemStack) value).clone();
            }
            return items;
        }

        void restore(Player player) {
            PlayerInventory inventory = player.getInventory();
            inventory.clear();
            inventory.setContents(cloneArray(contents));
            inventory.setArmorContents(cloneArray(armor));
            setOffhand(inventory, offhand == null ? null : offhand.clone());
            ItemStack cursorCopy = cursor == null ? null : cursor.clone();
            player.setItemOnCursor(cursorCopy);
            inventory.setHeldItemSlot(Math.max(0, Math.min(8, heldSlot)));
            player.setLevel(level);
            player.setExp(exp);
            player.setGameMode(gameMode);
            player.setHealthScale(healthScale);
            player.setHealth(Math.max(1.0, Math.min(player.getMaxHealth(), health)));
            player.setFoodLevel(food);
            player.setSaturation(saturation);
            player.setFireTicks(0);
            player.setAllowFlight(allowFlight);
            player.setFlying(allowFlight && flying);
            for (PotionEffect effect : player.getActivePotionEffects()) player.removePotionEffect(effect.getType());
            for (PotionEffect effect : effects) player.addPotionEffect(effect);
            player.updateInventory();
        }

        private static ItemStack[] cloneArray(ItemStack[] source) {
            ItemStack[] copy = new ItemStack[source.length];
            for (int i = 0; i < source.length; i++) copy[i] = source[i] == null ? null : source[i].clone();
            return copy;
        }
    }
}
