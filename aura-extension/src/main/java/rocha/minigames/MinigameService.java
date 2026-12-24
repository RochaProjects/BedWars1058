package rocha.minigames;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.WorldCreator;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.Block;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.weather.WeatherChangeEvent;
import org.bukkit.event.world.WorldLoadEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import rocha.aura.api.extension.ExtensionContext;
import rocha.aura.api.presence.PresenceContext;
import rocha.aura.api.presence.PresenceTeam;
import rocha.aura.api.presence.SidebarContent;
import rocha.aura.api.session.ContextSessionApi;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Lobby2 + FFA (Mace/NoDebuff/Axe) on the Lite contracts. This extension is never
 * the owner of survival inventory, XP, tab, nametag or scoreboard:
 * entering/leaving goes through sessions() (host journals the
 * complete survival snapshot before teleporting and restores it on
 * exit/disconnect/crash), the level bar is visual-only, rewards are
 * idempotent server money (never credits), and tab/nametag/sidebar
 * are declared through presence() for the host to compose.
 *
 * <p>What the extension does own: minigame state (lobby/match),
 * match kit, arena spawns/bounds, stats/level in its data folder,
 * and the rejoin window. Death inside drops nothing and loses no
 * survival XP (host rule, HIGHEST); respawn here only re-kits in the
 * same arena and never recaptures a snapshot.
 */
public final class MinigameService implements Listener {
    enum Place { LOBBY, FFA, BEDWARS, DUEL }

    static final String PROFILE_ID = "bedwarsandminigames";
    static final String MODE_LOBBY = "lobby";
    static final String MODE_MACE = "mace_pvp";
    static final String MODE_NODEBUFF = "nodebuff";
    static final String MODE_AXE = "axe_pvp";
    static final String MODE_BEDWARS = BedwarsEngine.MODE_ID;
    static final String MODE_DUEL = DuelEngine.MODE_ID;
    private static final String ADMIN_PERMISSION =
            "aura.minigames.admin";

    private final ExtensionContext context;
    private final MinigamesLang lang;
    private final MinigamesConfig config;
    private final PlayerDataStore data;
    private final MinigameModes modes = new MinigameModes();
    private final Map<UUID, Place> places = new ConcurrentHashMap<>();
    private final Map<UUID, String> ffaModeByPlayer =
            new ConcurrentHashMap<>();
    private record Pending(Place target, String modeId, Runnable onArrival) {}
    private final Map<UUID, Pending> pending = new ConcurrentHashMap<>();
    private final BedrockForms forms;
    private final BedwarsHud hud;
    private final BedwarsEngine bedwars;
    private final DuelEngine duel;
    private boolean enginesStarted;
    private final Map<UUID, Long> lastBoundsCheck =
            new ConcurrentHashMap<>();
    private final Map<UUID, Long> lastLobbyItemClick =
            new ConcurrentHashMap<>();
    private MinigamesMenu menu;
    /** World-rule signatures already applied (world|kind|rules),
     *  so entry paths never re-apply or re-log; a world reload
     *  clears its signature in onWorldLoad. */
    private final java.util.Set<String> appliedWorldRules =
            ConcurrentHashMap.newKeySet();

    public MinigameService(ExtensionContext context, MinigamesLang lang,
                           MinigamesConfig config, PlayerDataStore data,
                           BedrockForms forms) {
        this.context = context;
        this.lang = lang;
        this.config = config;
        this.data = data;
        this.forms = forms;
        this.hud = new BedwarsHud(context, lang);
        this.bedwars = new BedwarsEngine(context, lang, config, data,
                this, forms, hud);
        this.duel = new DuelEngine(context, lang, config, data, this,
                forms);
        modes.register(new FfaMode(MODE_MACE, "MacePvP",
                Material.MACE), "mace", "macepvp", "ffa");
        modes.register(new FfaMode(MODE_NODEBUFF, "NoDebuff",
                Material.SPLASH_POTION), "nodebuff", "no-debuff");
        modes.register(new FfaMode(MODE_AXE, "AxePvP",
                Material.DIAMOND_AXE), "axe", "axepvp", "axe_pvp");
        modes.register(new BedwarsMode(), "bw", "bedwars1058");
        modes.register(new DuelMode(), "duelo", "1v1");
    }

    private final class BedwarsMode
            implements MinigameModes.ModeHandler {
        @Override public String id() { return MODE_BEDWARS; }
        @Override public String labelPt() { return "BedWars"; }
        @Override public String labelEn() { return "BedWars"; }
        @Override public Material icon() { return Material.RED_BED; }
        @Override public boolean playable() { return true; }
        @Override public void enter(Player player) {
            enterBedwars(player, null);
        }
    }

    private final class DuelMode implements MinigameModes.ModeHandler {
        @Override public String id() { return MODE_DUEL; }
        @Override public String labelPt() { return "Duelo"; }
        @Override public String labelEn() { return "Duel"; }
        @Override public Material icon() {
            return Material.IRON_SWORD;
        }
        @Override public boolean playable() { return true; }
        @Override public void enter(Player player) {
            enterDuel(player);
        }
    }

    BedwarsEngine bedwars() { return bedwars; }
    MinigamesConfig config() { return config; }
    int bedwarsGroupPlayers(String group) {
        return bedwars.groupPlayerCount(group);
    }
    int bedwarsGroupMaps(String group) {
        return bedwars.groupMapCount(group);
    }
    int bedwarsGroupQueue(String group) {
        return bedwars.groupQueueCount(group);
    }
    int bedwarsArenaQueue(String arenaId) {
        return bedwars.arenaQueueCount(arenaId);
    }
    String bedwarsArenaStatus(String arenaId) {
        return bedwars.arenaStatus(arenaId);
    }
    int duelPlayingCount(String kitMode) {
        return duel.playingCount(kitMode);
    }
    int duelQueueCount(String kitMode) {
        return duel.queueCount(kitMode);
    }
    java.util.List<ArenaDef> bedwarsArenas() { return config.arenas(); }
    DuelEngine duel() { return duel; }
    BedrockForms forms() { return forms; }
    boolean inBedwarsMatch(Player player) {
        return bedwars.inMatch(player) || bedwars.inQueue(player);
    }
    Place placeOf(Player player) {
        return places.get(player.getUniqueId());
    }
    void setPlace(Player player, Place place) {
        places.put(player.getUniqueId(), place);
    }
    void clearPlace(Player player) {
        places.remove(player.getUniqueId());
    }
    void runOnPlayerThread(Player player, Runnable task) {
        try {
            player.getScheduler().run(context.plugin(),
                    scheduled -> task.run(), null);
        } catch (Throwable ignored) {
            Bukkit.getScheduler().runTask(context.plugin(), task);
        }
    }
    void showVisualLevel(Player player) {
        ContextSessionApi sessions = context.sessions();
        if (sessions != null && config.visualLevelBar()) {
            var stats = stats(player.getUniqueId());
            sessions.showVisualLevel(player, stats.progress(),
                    stats.level());
        }
    }

    private final class FfaMode implements MinigameModes.ModeHandler {
        private final String id;
        private final String label;
        private final Material icon;
        FfaMode(String id, String label, Material icon) {
            this.id = id; this.label = label; this.icon = icon;
        }
        @Override public String id() { return id; }
        @Override public String labelPt() { return label; }
        @Override public String labelEn() { return label; }
        @Override public Material icon() { return icon; }
        @Override public boolean playable() { return true; }
        @Override public void enter(Player player) {
            enterFfa(player, id);
        }
    }

    void menu(MinigamesMenu menu) { this.menu = menu; }
    public MinigameModes modes() { return modes; }
    public PlayerDataStore.Stats stats(UUID playerId) {
        return data.stats(playerId);
    }
    public int bedwarsPlayerCount() { return bedwars.playerCount(); }
    public int duelPlayerCount() { return duel.playerCount(); }

    public int macePlayerCount() { return ffaPlayerCount(MODE_MACE); }
    public int ffaPlayerCount(String modeId) {
        int count = 0;
        for (String mode : ffaModeByPlayer.values())
            if (mode.equals(modeId)) count++;
        return count;
    }
    String ffaModeOf(Player player) {
        return ffaModeByPlayer.getOrDefault(player.getUniqueId(),
                MODE_MACE);
    }
    String ffaDisplay(String modeId) {
        var mode = config.ffaMode(modeId);
        return mode == null ? modeId : mode.display();
    }
    public boolean inProfile(Player player) {
        return isProfileWorld(player.getWorld());
    }
    boolean isProfileWorld(World world) {
        return world != null && config.profileWorlds().stream()
                .anyMatch(name -> Worlds.matches(world, name));
    }
    boolean isProfileWorld(String worldName) {
        return worldName != null && config.profileWorlds().stream()
                .anyMatch(name -> Worlds.idOf(name)
                        .equals(Worlds.idOf(worldName)));
    }
    private boolean inLobbyWorld(Player player) {
        return Worlds.matches(player.getWorld(), config.lobbyWorld());
    }
    private boolean inArenaWorld(Player player) {
        return Worlds.matches(player.getWorld(), config.arenaWorld());
    }

    // ---- entry / exit (host session owns the survival swap) ----

    public void enterLobby(Player player) {
        bedwars.leaveQueue(player);
        duel.leaveQueue(player);
        Place place = places.get(player.getUniqueId());
        if (place == Place.BEDWARS) {
            bedwars.leave(player, true);
            return;
        }
        if (place == Place.DUEL) {
            duel.leave(player, true);
            return;
        }
        if (place == Place.FFA
                || (inProfile(player) && !inLobbyWorld(player))) {
            backToLobby(player);
            return;
        }
        if (inLobbyWorld(player) && hasSession(player)) {
            applyLobby(player);
            if (menu != null) menu.open(player);
            return;
        }
        enterContext(player, Place.LOBBY);
    }

    /** NPC/menu entry: Solo/Duplas/Trios selector (old process);
     *  a named arena/group joins directly. */
    public void enterBedwars(Player player, String arenaId) {
        duel.leaveQueue(player);
        if (placeOf(player) == Place.DUEL
                || placeOf(player) == Place.FFA) {
            player.sendMessage(lang.tr("bedwars.busy-self"));
            return;
        }
        if (arenaId == null || arenaId.isBlank()) {
            ensureInside(player, () -> {
                if (menu != null) menu.openBedwars(player);
                else bedwars.join(player, null);
            });
            return;
        }
        ensureInside(player, () -> bedwars.join(player, arenaId));
    }

    public void enterDuel(Player player) {
        bedwars.leaveQueue(player);
        ensureInside(player, () -> {
            if (menu != null) menu.openDuelModes(player);
            else duel.openSelector(player, MODE_MACE);
        });
    }

    /**
     * Runs {@code action} once the player is inside the host
     * session (snapshot journaled by the Lite first). Already
     * inside runs now; entering never recaptures the snapshot.
     */
    void ensureInside(Player player, Runnable action) {
        if (inProfile(player) && hasSession(player)) {
            action.run();
            return;
        }
        enterContext(player, Place.LOBBY, action);
    }

    public void enterMace(Player player) {
        enterFfa(player, MODE_MACE);
    }

    public void enterFfa(Player player, String modeId) {
        bedwars.leaveQueue(player);
        duel.leaveQueue(player);
        if (placeOf(player) == Place.BEDWARS
                || placeOf(player) == Place.DUEL) {
            player.sendMessage(lang.tr("bedwars.busy-self"));
            return;
        }
        if (places.get(player.getUniqueId()) == Place.FFA
                && modeId.equals(ffaModeOf(player))
                && inArenaWorld(player)) {
            player.sendMessage(lang.tr("lobby.already"));
            return;
        }
        if (inProfile(player) && hasSession(player)) {
            startFfa(player, modeId);
            return;
        }
        enterContext(player, Place.FFA, modeId, null);
    }

    private boolean hasSession(Player player) {
        ContextSessionApi sessions = context.sessions();
        return sessions != null && sessions.currentSession(
                player.getUniqueId()).isPresent();
    }

    private void enterContext(Player player, Place target) {
        enterContext(player, target, MODE_LOBBY, null);
    }

    private void enterContext(Player player, Place target,
                              Runnable onArrival) {
        enterContext(player, target, MODE_LOBBY, onArrival);
    }

    private void enterContext(Player player, Place target,
                              String modeId, Runnable onArrival) {
        ContextSessionApi sessions = context.sessions();
        if (sessions == null || context.presence() == null) {
            player.sendMessage(lang.tr("lobby.unavailable"));
            return;
        }
        ensureWorlds();
        // Gate: entry world must really exist (provisioned pack or
        // owner world); never fabricate lobby2 to enter.
        if (ensureWorld(config.lobbyWorld()) == null) {
            player.sendMessage(lang.tr("lobby.world-unavailable"));
            return;
        }
        var result = sessions.enterContext(player, PROFILE_ID, modeId);
        switch (result) {
            case STARTED, ALREADY_INSIDE -> {
                pending.put(player.getUniqueId(),
                        new Pending(target, modeId, onArrival));
                awaitArrival(player, target, 40);
            }
            case SESSION_OPEN ->
                    player.sendMessage(lang.tr("lobby.session-open"));
            case REFUSED, FAILED ->
                    player.sendMessage(lang.tr("lobby.unavailable"));
        }
    }

    /** Entry teleport is async in the host; apply state on arrival. */
    private void awaitArrival(Player player, Place target, int tries) {
        Pending waiting = pending.get(player.getUniqueId());
        if (!player.isOnline() || waiting == null
                || waiting.target() != target) return;
        if (inProfile(player) && hasSession(player)) {
            pending.remove(player.getUniqueId());
            if (waiting.onArrival() != null) {
                // Mode entry (BedWars/duel): the engine teleports
                // from the lobby entry point into its arena.
                if (placeOf(player) == null)
                    places.put(player.getUniqueId(), Place.LOBBY);
                waiting.onArrival().run();
            } else if (target == Place.FFA) startFfa(player, waiting.modeId());
            else {
                applyLobby(player);
                player.sendMessage(lang.tr("lobby.entered"));
            }
            return;
        }
        if (tries <= 0) {
            pending.remove(player.getUniqueId());
            player.sendMessage(lang.tr("lobby.unavailable"));
            return;
        }
        later(player, 5, () -> awaitArrival(player, target, tries - 1));
    }

    public void leaveToSurvival(Player player) {
        ContextSessionApi sessions = context.sessions();
        if (sessions == null) {
            player.sendMessage(lang.tr("lobby.unavailable"));
            return;
        }
        if (!hasSession(player) && !inProfile(player)) {
            player.sendMessage(lang.tr("leave.not-inside"));
            return;
        }
        data.clearRejoin(player.getUniqueId());
        pending.remove(player.getUniqueId());
        // Match state resolves first (elimination/forfeit); the
        // host then restores the exact survival snapshot.
        hud.hide(player);
        bedwars.detachForSurvival(player);
        duel.leave(player, false);
        var result = sessions.exitContext(player);
        hud.hide(player);
        if (result == ContextSessionApi.ExitResult.FAILED) {
            player.sendMessage(lang.tr("lobby.unavailable"));
            return;
        }
        // Presence/sidebar/state clear on the world change out, so
        // the tab keeps the minigame context until the player is
        // really back in survival with the snapshot applied.
        player.sendMessage(lang.tr("leave.survival"));
    }

    /** /minigames sair: leave the match to lobby2, else survival. */
    public void leaveMatchOrSurvival(Player player) {
        Place place = placeOf(player);
        if (place == Place.BEDWARS || bedwars.inQueue(player)) {
            bedwars.leave(player, true);
            if (placeOf(player) == Place.BEDWARS)
                backToLobby(player);
            return;
        }
        if (place == Place.DUEL || duel.inDuel(player)) {
            duel.leave(player, true);
            return;
        }
        if (place == Place.FFA) {
            backToLobby(player);
            player.sendMessage(lang.tr("leave.lobby"));
            return;
        }
        leaveToSurvival(player);
    }

    void backToLobby(Player player) {
        World lobby = ensureWorld(config.lobbyWorld());
        if (lobby == null) {
            player.sendMessage(lang.tr("lobby.unavailable"));
            return;
        }
        places.put(player.getUniqueId(), Place.LOBBY);
        if (!player.teleport(lobbySpawn(lobby))) {
            player.sendMessage(lang.tr("lobby.unavailable"));
            return;
        }
        applyLobby(player);
        player.sendMessage(lang.tr("leave.lobby"));
    }

    /** NPC Mundos / /minigames mundos: host worlds menu; picking
     *  survival/lobby leaves the profile and the host restores
     *  the survival snapshot on the way out. */
    public void openWorlds(Player player) {
        if (!context.openMenu(player, "mundos"))
            player.sendMessage(lang.tr("lobby.unavailable"));
    }

    public void sendStats(Player player) {
        var stats = stats(player.getUniqueId());
        player.sendMessage(lang.tr("stats.header"));
        player.sendMessage(lang.tr("stats.line",
                "level", Integer.toString(stats.level()),
                "xp", Integer.toString(stats.levelXp()),
                "next", Integer.toString(stats.nextLevelCost()),
                "kills", Integer.toString(stats.kills()),
                "deaths", Integer.toString(stats.deaths()),
                "games", Integer.toString(stats.games()),
                "wins", Integer.toString(stats.wins()),
                "beds", Integer.toString(stats.beds()),
                "duelwins", Integer.toString(stats.duelWins()),
                "duellosses", Integer.toString(stats.duelLosses())));
    }

    public void rejoin(Player player) {
        String mode = data.rejoinMode(player.getUniqueId(),
                System.currentTimeMillis());
        if (mode == null) {
            player.sendMessage(lang.tr("rejoin.none"));
            return;
        }
        if (hasSession(player)) {
            player.sendMessage(lang.tr("lobby.session-open"));
            return;
        }
        String detail = data.rejoinDetail(player.getUniqueId());
        if (MODE_BEDWARS.equals(mode)) {
            ensureInside(player, () -> {
                if (!bedwars.rejoin(player, detail)) {
                    data.clearRejoin(player.getUniqueId());
                    player.sendMessage(lang.tr("rejoin.none"));
                    applyLobby(player);
                }
            });
            return;
        }
        data.clearRejoin(player.getUniqueId());
        enterFfa(player, mode);
    }

    // ---- lobby / match state ----

    void applyLobby(Player player) {
        places.put(player.getUniqueId(), Place.LOBBY);
        ffaModeByPlayer.remove(player.getUniqueId());
        // Back in the lobby the match HUD never stays up, whatever
        // path brought the player here (leave, match end, menu).
        hud.hide(player);
        changeMode(player, MODE_LOBBY);
        clearMinigameInventory(player);
        PlayerInventory inventory = player.getInventory();
        // Old lobby-items (config.yml): stats head slot 0, arena
        // selector compass slot 4, leave bed slot 8.
        inventory.setItem(0, lobbyItem(Material.PLAYER_HEAD, "stats",
                "lobby.item-stats", "lobby.item-stats-lore"));
        inventory.setItem(4, lobbyItem(Material.COMPASS, "menu",
                "lobby.item-menu", "lobby.item-menu-lore"));
        inventory.setItem(8, lobbyItem(Material.RED_BED, "leave",
                "lobby.item-leave", "lobby.item-leave-lore"));
        inventory.setHeldItemSlot(4);
        player.setGameMode(GameMode.ADVENTURE);
        heal(player);
        refreshVisuals(player);
    }

    ItemStack lobbyItem(Material material, String action,
                                String nameKey, String loreKey) {
        ItemStack stack = new ItemStack(material);
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(lang.tr(nameKey));
            meta.setLore(List.of(lang.tr(loreKey)));
            meta.getPersistentDataContainer().set(
                    new NamespacedKey(context.plugin(),
                            "minigames_lobby_item"),
                    PersistentDataType.STRING, action);
            stack.setItemMeta(meta);
        }
        return stack;
    }

    private void startFfa(Player player, String modeId) {
        var mode = config.ffaMode(modeId);
        World arena = ensureWorld(config.arenaWorld());
        Location spawn = arena == null || mode == null ? null
                : ffaSpawn(arena, modeId);
        if (spawn == null || !hasKit(modeId)) {
            player.sendMessage(lang.tr("ffa.arena-unavailable",
                    "mode", ffaDisplay(modeId)));
            if (inProfile(player)) backToLobby(player);
            return;
        }
        boolean firstEntry = places.get(player.getUniqueId())
                != Place.FFA
                || !modeId.equals(ffaModeOf(player));
        places.put(player.getUniqueId(), Place.FFA);
        ffaModeByPlayer.put(player.getUniqueId(), modeId);
        if (!player.teleport(spawn)) {
            places.put(player.getUniqueId(), Place.LOBBY);
            ffaModeByPlayer.remove(player.getUniqueId());
            player.sendMessage(lang.tr("ffa.arena-unavailable",
                    "mode", ffaDisplay(modeId)));
            return;
        }
        hud.hide(player);
        changeMode(player, modeId);
        applyKit(player, modeId);
        refreshVisuals(player);
        if (firstEntry) {
            data.recordGame(player.getUniqueId());
            player.sendMessage(lang.tr("ffa.entered",
                    "mode", ffaDisplay(modeId)));
            announceJoin(player, modeId);
        }
    }

    private void announceJoin(Player player, String modeId) {
        if (!config.announceJoin()) return;
        String command = switch (modeId) {
            case MODE_NODEBUFF -> "/minigames nodebuff";
            case MODE_AXE -> "/minigames axepvp";
            default -> "/minigames macepvp";
        };
        String text = MinigamesLang.plain(lang.tr("ffa.announce",
                "player", player.getName(),
                "mode", ffaDisplay(modeId)))
                .replace("[Entrar]", "").replace("[Join]", "").trim();
        String button = lang.portuguese() ? "[Entrar]" : "[Join]";
        Component message = Component.text(text + " ",
                        NamedTextColor.GRAY)
                .append(Component.text(button, NamedTextColor.GREEN)
                        .clickEvent(ClickEvent.runCommand(command)));
        for (Player viewer : Bukkit.getOnlinePlayers()) {
            if (places.get(viewer.getUniqueId()) == Place.FFA)
                continue;
            viewer.sendMessage(message);
        }
    }

    /** Old kit for the mode (kits.yml seeded/owner); no invented
     *  fallback kit when it is missing. */
    boolean hasKit(String modeId) {
        File file = config.kitFile();
        if (!file.isFile()) return false;
        YamlConfiguration kits = YamlConfiguration
                .loadConfiguration(file);
        List<?> contents = kits.getList("kits." + modeId
                + ".contents");
        return contents != null && !contents.isEmpty();
    }

    void applyKit(Player player, String modeId) {
        clearMinigameInventory(player);
        applySavedKit(player, modeId);
        player.setGameMode(GameMode.SURVIVAL);
        heal(player);
        player.setNoDamageTicks(60);
    }

    boolean applySavedKit(Player player, String modeId) {
        File file = config.kitFile();
        if (!file.isFile()) return false;
        YamlConfiguration kits = YamlConfiguration
                .loadConfiguration(file);
        List<?> contents = kits.getList("kits." + modeId
                + ".contents");
        if (contents == null || contents.isEmpty()) return false;
        PlayerInventory inventory = player.getInventory();
        inventory.setContents(toItems(contents,
                inventory.getContents().length));
        List<?> armor = kits.getList("kits." + modeId + ".armor");
        if (armor != null)
            inventory.setArmorContents(toItems(armor, 4));
        ItemStack offhand = kits.getItemStack(
                "kits." + modeId + ".offhand");
        inventory.setItemInOffHand(
                offhand == null ? null : offhand.clone());
        return true;
    }

    private ItemStack[] toItems(List<?> raw, int size) {
        ItemStack[] items = new ItemStack[size];
        for (int i = 0; i < Math.min(size, raw.size()); i++)
            if (raw.get(i) instanceof ItemStack stack)
                items[i] = stack.clone();
        return items;
    }

    void clearMinigameInventory(Player player) {
        PlayerInventory inventory = player.getInventory();
        inventory.clear();
        inventory.setArmorContents(new ItemStack[4]);
        inventory.setItemInOffHand(null);
        player.setItemOnCursor(null);
        for (PotionEffect effect
                : List.copyOf(player.getActivePotionEffects()))
            player.removePotionEffect(effect.getType());
        player.setFlying(false);
        player.setAllowFlight(false);
        player.setFireTicks(0);
        player.setFallDistance(0);
    }

    void heal(Player player) {
        var maxHealth = player.getAttribute(Attribute.MAX_HEALTH);
        if (maxHealth != null) player.setHealth(maxHealth.getValue());
        player.setFoodLevel(20);
        player.setSaturation(20f);
        player.setExhaustion(0f);
    }

    void changeMode(Player player, String modeId) {
        ContextSessionApi sessions = context.sessions();
        if (sessions != null) sessions.changeMode(player, modeId);
    }

    /** Presence + sidebar + visual bar, all declared to the host. */
    void refreshVisuals(Player player) {
        if (context.presence() == null) return;
        Place place = places.get(player.getUniqueId());
        if (place == null) return;
        if (place == Place.BEDWARS) {
            bedwars.refreshVisuals(player);
            return;
        }
        if (place == Place.DUEL) {
            duel.refreshVisuals(player);
            return;
        }
        var stats = stats(player.getUniqueId());
        String[] tokens = {
                "level", Integer.toString(stats.level()),
                "xp", Integer.toString(stats.levelXp()),
                "next", Integer.toString(stats.nextLevelCost()),
                "kills", Integer.toString(stats.kills()),
                "deaths", Integer.toString(stats.deaths())};
        if (place == Place.LOBBY) {
            context.presence().setPresence(player,
                    PresenceContext.lobby("minigames", "Minigames",
                            "Minigames")
                            .withLabelKey("presence.context.minigames"));
            context.presence().setSidebar(player, lobbySidebar(
                    player, stats));
        } else {
            String modeId = ffaModeOf(player);
            String display = ffaDisplay(modeId);
            String[] ffaTokens = java.util.Arrays.copyOf(tokens,
                    tokens.length + 2);
            ffaTokens[tokens.length] = "mode";
            ffaTokens[tokens.length + 1] = display;
            context.presence().setPresence(player,
                    PresenceContext.match(modeId.replace("_", ""),
                            display, display,
                            PresenceTeam.of("ffa", display,
                                    NamedTextColor.GOLD)));
            context.presence().setSidebar(player, SidebarContent.of(
                    lang.raw("pt-BR", "sidebar.ffa-title", ffaTokens),
                    lang.raw("en-US", "sidebar.ffa-title", ffaTokens),
                    lang.rawList("pt-BR", "sidebar.ffa-lines",
                            ffaTokens),
                    lang.rawList("en-US", "sidebar.ffa-lines",
                            ffaTokens)));
        }
        ContextSessionApi sessions = context.sessions();
        if (sessions != null && config.visualLevelBar())
            sessions.showVisualLevel(player, stats.progress(),
                    stats.level());
    }

    /**
     * Original lobby sidebar: level, progress bar, player,
     * coins, wins, kills, server. Coins come from the host
     * balance contract; without it the line is omitted rather
     * than showing an invented number.
     */
    private SidebarContent lobbySidebar(Player player,
            PlayerDataStore.Stats stats) {
        List<String> pt = new ArrayList<>();
        List<String> en = new ArrayList<>();
        String[] tokens = {
                "level", Integer.toString(stats.level()),
                "current", Integer.toString(stats.levelXp()),
                "required", Integer.toString(stats.nextLevelCost()),
                "player", player.getName(),
                "wins", Integer.toString(stats.wins()),
                "kills", Integer.toString(stats.kills())};
        for (boolean portuguese : new boolean[] {true, false}) {
            String language = portuguese ? "pt-BR" : "en-US";
            List<String> lines = portuguese ? pt : en;
            lines.add(lang.raw(language, "sidebar.lobby-level",
                    tokens));
            lines.add("");
            lines.add(lang.raw(language, "sidebar.lobby-progress",
                    tokens));
            lines.add(progressBar(stats.progress()));
            lines.add("");
            lines.add("&7" + player.getName());
            lines.add("");
            Long balance = hostBalanceCents(player);
            if (balance != null) {
                lines.add(lang.raw(language, "sidebar.lobby-coins",
                        "money", Long.toString(balance / 100)));
                lines.add("");
            }
            lines.add(lang.raw(language, "sidebar.lobby-wins",
                    tokens));
            lines.add(lang.raw(language, "sidebar.lobby-kills",
                    tokens));
            lines.add("");
            if (!config.serverIp().isBlank())
                lines.add(lang.raw(language, "sidebar.server-line",
                        "serverIp", config.serverIp()));
        }
        boolean alt = (System.currentTimeMillis() / 1000) % 2 == 0;
        String titleKey = alt ? "sidebar.bedwars-title"
                : "sidebar.bedwars-title-alt";
        // Bedrock lobby2 is the level chip only (reference
        // BedrockSidebarHud); Java keeps the full sidebar above.
        List<String> bedrock = BedrockSidebar.lobby(stats.level());
        return SidebarContent.of(lang.raw("pt-BR", titleKey),
                lang.raw("en-US", titleKey), pt, en)
                .withBedrockObjective("rocha.bedwars/ui", "rocha.bedwars/ui")
                .withBedrockLines(bedrock, bedrock);
    }

    static String progressBar(float progress) {
        int filled = Math.round(Math.max(0f,
                Math.min(1f, progress)) * 10);
        return "&a" + "■".repeat(filled) + "&7"
                + "■".repeat(10 - filled);
    }

    private Long hostBalanceCents(Player player) {
        try {
            ContextSessionApi sessions = context.sessions();
            return sessions == null ? null
                    : sessions.balanceCents(player.getUniqueId());
        } catch (Throwable ignored) {
            return null;
        }
    }

    void clearVisuals(Player player) {
        if (context.presence() != null) {
            context.presence().clearPresence(player);
            context.presence().clearSidebar(player);
        }
        hud.hide(player);
        ContextSessionApi sessions = context.sessions();
        if (sessions != null) sessions.clearVisualLevel(player);
    }

    // ---- worlds: load existing only, never fabricate ----

    void ensureWorlds() {
        ensureWorld(config.lobbyWorld());
        ensureWorld(config.arenaWorld());
        for (ArenaDef def : config.arenas())
            ensureWorld(def.worldName());
        applyWorldRules();
        if (!enginesStarted) {
            enginesStarted = true;
            bedwars.start();
            duel.start();
        } else {
            bedwars.ensureArenas();
            duel.ensureArenas();
        }
    }

    /**
     * Loads a world that already exists on disk (provisioned pack
     * or owner world, dimension or legacy layout). Absent world =
     * null and the mode is unavailable PT/EN; no FLAT world and
     * no platform is fabricated. Profile worlds do get the
     * reference gamerules (WorldRules) once loaded: that is the
     * old engine behaviour, not an edit of survival worlds.
     */
    World ensureWorld(String name) {
        World world = Worlds.resolve(name);
        if (world != null) return world;
        if (!config.worldFolderExists(name)) return null;
        try {
            // Existing dimension folder only: WorldCreator by path
            // opens dimensions/minecraft/<path> on Paper 26.1+.
            World loaded = new WorldCreator(Worlds.pathOf(name))
                    .createWorld();
            if (loaded != null && !Worlds.matches(loaded, name))
                loaded = Worlds.resolve(name);
            if (loaded == null)
                context.logger().warning("[mundos] " + name
                    + " existe no disco mas nao carregou"
                    + " (exists on disk but did not load).");
            return loaded;
        } catch (Throwable failure) {
            context.logger().warning("[mundos] " + name
                + " falhou ao carregar / failed to load: " + failure);
            return null;
        }
    }

    /** Reference gamerules on every loaded profile world. */
    void applyWorldRules() {
        for (World world : Bukkit.getWorlds())
            if (isProfileWorld(world)) applyWorldRules(world);
    }

    /**
     * Applies WorldRules to one profile world, classified as
     * lobby2 / BedWars arena / minigames FFA-duel / other
     * profile world. Idempotent per world+kind+rules signature;
     * a reload re-applies through onWorldLoad.
     */
    void applyWorldRules(World world) {
        if (world == null || !isProfileWorld(world)) return;
        WorldRules.Kind kind;
        List<String> arenaRules = List.of();
        ArenaDef arena = null;
        for (ArenaDef def : config.arenas())
            if (Worlds.matches(world, def.worldName())) {
                arena = def;
                break;
            }
        if (Worlds.matches(world, config.lobbyWorld()))
            kind = WorldRules.Kind.LOBBY;
        else if (arena != null) {
            kind = WorldRules.Kind.ARENA;
            arenaRules = arena.gameRules();
        } else if (Worlds.matches(world, config.arenaWorld()))
            kind = WorldRules.Kind.MINIGAMES;
        else
            kind = WorldRules.Kind.PROFILE;
        String signature = world.getName() + "|" + kind + "|"
                + WorldRules.rulesFor(kind, arenaRules);
        if (!appliedWorldRules.add(signature)) return;
        WorldRules.apply(world, kind, arenaRules,
                context.logger());
    }

    World ensureWorldRaw(String name) {
        return ensureWorld(name);
    }

    Location lobbySpawn(World lobby) {
        MinigamesConfig.Point point = config.lobbySpawn();
        if (point != null) return new Location(lobby, point.x(),
                point.y(), point.z(), point.yaw(), point.pitch());
        Location spawn = lobby.getSpawnLocation();
        return spawn.clone().add(0.5, 0, 0.5);
    }

    /** Wild arena spawn: shared-spawns offset from the arena
     *  center (old RochaMinigames config), facing the center.
     *  Owner-saved Mace spawns still win for MacePvP. */
    Location ffaSpawn(World arena, String modeId) {
        if (MODE_MACE.equals(modeId)
                && !config.maceSpawns().isEmpty()) {
            MinigamesConfig.Point point = config.maceSpawns().get(
                    ThreadLocalRandom.current().nextInt(
                            config.maceSpawns().size()));
            return safeSpawn(new Location(arena, point.x(), point.y(),
                    point.z(), point.yaw(), point.pitch()));
        }
        var mode = config.ffaMode(modeId);
        var wild = mode == null ? null
                : config.ffaArena(mode.arenaId());
        if (wild == null || config.sharedSpawns().isEmpty())
            return null;
        MinigamesConfig.Point offset = config.sharedSpawns().get(
                ThreadLocalRandom.current().nextInt(
                        config.sharedSpawns().size()));
        return sharedSpawn(arena, wild, offset);
    }

    Location sharedSpawn(World arena, MinigamesConfig.FfaArena wild,
                         MinigamesConfig.Point offset) {
        double x = wild.center().x() + offset.x() + 0.5;
        double y = wild.center().y() + offset.y();
        double z = wild.center().z() + offset.z() + 0.5;
        float yaw = (float) Math.toDegrees(Math.atan2(
                -(wild.center().x() + 0.5 - x),
                wild.center().z() + 0.5 - z));
        return safeSpawn(new Location(arena, x, y, z, yaw, 0f));
    }

    /** Mirrored shared spawn for the second duelist (old duel). */
    Location mirroredSpawn(World arena,
                           MinigamesConfig.FfaArena wild,
                           Location base) {
        double mirrorX = wild.center().x() + 0.5
                - (base.getX() - (wild.center().x() + 0.5));
        double mirrorZ = wild.center().z() + 0.5
                - (base.getZ() - (wild.center().z() + 0.5));
        float yaw = (float) Math.toDegrees(Math.atan2(
                -(wild.center().x() + 0.5 - mirrorX),
                wild.center().z() + 0.5 - mirrorZ));
        return safeSpawn(new Location(arena, mirrorX, base.getY(),
                mirrorZ, yaw, 0f));
    }

    /** Nudges a spawn up out of blocks; never edits the arena. */
    private Location safeSpawn(Location location) {
        Location candidate = location.clone();
        for (int i = 0; i < 8; i++) {
            Block feet = candidate.getBlock();
            Block head = candidate.clone().add(0, 1, 0).getBlock();
            if (feet.isPassable() && head.isPassable())
                return candidate;
            candidate.add(0, 1, 0);
        }
        return location;
    }

    // ---- admin setup ----

    public void adminSaveKit(Player player) {
        adminSaveKit(player, MODE_MACE);
    }

    public void adminSaveKit(Player player, String modeId) {
        File file = new File(context.dataFolder(), "kits.yml");
        YamlConfiguration kits = YamlConfiguration.loadConfiguration(file);
        String base = "kits." + modeId;
        kits.set(base + ".contents", Arrays.asList(
                player.getInventory().getContents()));
        kits.set(base + ".armor", Arrays.asList(
                player.getInventory().getArmorContents()));
        kits.set(base + ".offhand",
                player.getInventory().getItemInOffHand());
        try {
            context.dataFolder().mkdirs();
            kits.save(file);
            player.sendMessage(lang.tr("admin.kit-saved",
                    "mode", ffaDisplay(modeId)));
        } catch (Exception ex) {
            player.sendMessage(lang.tr("lobby.unavailable"));
        }
    }

    public void adminSaveDuelKit(Player player) {
        adminSaveKit(player, "duel");
    }

    public void adminForceStart(Player player) {
        bedwars.forceStart(player);
    }

    public void adminSetLobby(Player player) {
        Location at = player.getLocation();
        config.saveLobbySpawn(new MinigamesConfig.Point(at.getX(),
                at.getY(), at.getZ(), at.getYaw(), at.getPitch()));
        player.sendMessage(lang.tr("admin.lobby-set"));
    }

    public void adminSetSpawn(Player player, int index) {
        Location at = player.getLocation();
        config.saveMaceSpawn(index, new MinigamesConfig.Point(at.getX(),
                at.getY(), at.getZ(), at.getYaw(), at.getPitch()));
        player.sendMessage(lang.tr("admin.spawn-set",
                "index", Integer.toString(index)));
    }

    static boolean isAdmin(Player player) {
        return player.hasPermission(ADMIN_PERMISSION) || player.isOp();
    }

    void later(Player player, long ticks, Runnable task) {
        try {
            player.getScheduler().runDelayed(context.plugin(),
                    scheduled -> task.run(), null, ticks);
        } catch (Throwable ignored) {
            Bukkit.getScheduler().runTaskLater(context.plugin(), task,
                    ticks);
        }
    }

    // ---- listeners ----

    @EventHandler(priority = EventPriority.HIGH)
    public void onDeath(PlayerDeathEvent event) {
        Player victim = event.getEntity();
        Place place = places.get(victim.getUniqueId());
        if (place == Place.BEDWARS || place == Place.DUEL) return;
        if (place != Place.FFA) {
            if (inProfile(victim)) {
                event.getDrops().clear();
                event.setDroppedExp(0);
            }
            return;
        }
        // Host (HIGHEST) also clears drops/XP and keeps survival
        // level; here only minigame stats/reward are recorded.
        event.getDrops().clear();
        event.setDroppedExp(0);
        var victimStats = data.recordDeath(victim.getUniqueId());
        Player killer = victim.getKiller();
        if (killer != null && !killer.equals(victim)
                && places.get(killer.getUniqueId()) == Place.FFA
                && ffaModeOf(killer).equals(ffaModeOf(victim))) {
            data.recordKill(killer.getUniqueId(), config.killLevelXp());
            ContextSessionApi sessions = context.sessions();
            if (sessions != null && config.killRewardCents() > 0)
                sessions.rewardMoney(killer.getUniqueId(),
                        config.killRewardCents(), ffaModeOf(victim) + "-kill",
                        PlayerDataStore.killRewardKey(
                                victim.getUniqueId(),
                                victimStats.deaths()));
            killer.sendMessage(lang.tr("ffa.kill",
                    "player", victim.getName(),
                    "coins", Long.toString(
                            config.killRewardCents() / 100),
                    "xp", Integer.toString(config.killLevelXp())));
            refreshVisuals(killer);
            victim.sendMessage(lang.tr("ffa.death",
                    "player", killer.getName()));
        } else {
            victim.sendMessage(lang.tr("ffa.death-generic", "mode",
                    ffaDisplay(ffaModeOf(victim))));
        }
        refreshVisuals(victim);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onRespawn(PlayerRespawnEvent event) {
        Player player = event.getPlayer();
        Place place = places.get(player.getUniqueId());
        if (place == Place.BEDWARS || place == Place.DUEL) return;
        if (place == null && !inProfile(player)) return;
        // Respawn stays inside the context: the host never restores
        // survival state in the arena and no snapshot is recaptured.
        World world = ensureWorld(place == Place.FFA
                ? config.arenaWorld() : config.lobbyWorld());
        if (world != null) {
            Location respawn = place == Place.FFA
                    ? ffaSpawn(world, ffaModeOf(player))
                    : lobbySpawn(world);
            if (respawn != null) event.setRespawnLocation(respawn);
        }
        later(player, 2, () -> {
            if (!player.isOnline()) return;
            if (places.get(player.getUniqueId()) == Place.FFA) {
                applyKit(player, ffaModeOf(player));
                refreshVisuals(player);
            } else if (inProfile(player)) {
                applyLobby(player);
            }
        });
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onWorldChange(PlayerChangedWorldEvent event) {
        Player player = event.getPlayer();
        if (!inProfile(player)) {
            hud.hide(player);
            Place was = places.remove(player.getUniqueId());
            ffaModeByPlayer.remove(player.getUniqueId());
            if (was == Place.BEDWARS) bedwars.detachForSurvival(player);
            if (was == Place.DUEL) duel.leave(player, false);
            if (was != null
                    || isProfileWorld(event.getFrom()))
                clearVisuals(player);
            pending.remove(player.getUniqueId());
            return;
        }
        if (pending.containsKey(player.getUniqueId())) return;
        if (!hasSession(player)) return;
        // Arrived by another path (worlds menu, NPC): adopt the
        // context the host already journaled, never recapture.
        later(player, 3, () -> {
            if (!player.isOnline() || !inProfile(player)
                    || !hasSession(player)) return;
            Place place = places.get(player.getUniqueId());
            if (place == Place.BEDWARS || place == Place.DUEL) {
                refreshVisuals(player);
            } else if (place == Place.FFA
                    && inArenaWorld(player)) {
                refreshVisuals(player);
            } else if (inLobbyWorld(player)) {
                applyLobby(player);
            } else if (inArenaWorld(player)) {
                // Arrived in minigames without a mode (worlds
                // menu): back to lobby2, NPCs pick the mode.
                backToLobby(player);
            }
        });
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        Place place = places.remove(player.getUniqueId());
        String ffaMode = ffaModeByPlayer.remove(
                player.getUniqueId());
        pending.remove(player.getUniqueId());
        hud.hide(player);
        if (place == Place.BEDWARS) bedwars.onQuit(player);
        if (place == Place.DUEL) duel.onQuit(player);
        if (place == Place.FFA
                && config.rejoinWindowSeconds() > 0)
            data.markDisconnectedInMatch(player.getUniqueId(),
                    ffaMode == null ? MODE_MACE : ffaMode,
                    System.currentTimeMillis()
                            + config.rejoinWindowSeconds() * 1000L);
        // Host clears presence on quit and replays the journal on
        // join, returning the player to survival with the snapshot.
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        // A BedWars HUD from before the disconnect never survives
        // a rejoin outside the match; rejoining the match itself
        // re-shows it through refreshVisuals.
        if (!bedwars.inMatch(player)) hud.hide(player);
        offerRejoin(player, 12);
    }

    private void offerRejoin(Player player, int tries) {
        later(player, 10, () -> {
            if (!player.isOnline()) return;
            String mode = data.rejoinMode(player.getUniqueId(),
                    System.currentTimeMillis());
            if (mode == null) return;
            if (hasSession(player) || inProfile(player)) {
                // Host replay still returning the player to survival.
                if (tries > 0) offerRejoin(player, tries - 1);
                return;
            }
            player.sendMessage(lang.tr(
                    MODE_BEDWARS.equals(mode)
                            ? "rejoin.available-bedwars"
                            : "rejoin.available"));
        });
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Player player)) return;
        Place place = places.get(player.getUniqueId());
        if (place == Place.BEDWARS || place == Place.DUEL) return;
        if (place == Place.LOBBY) {
            event.setCancelled(true);
            return;
        }
        if (place == Place.FFA
                && event.getCause() == EntityDamageEvent.DamageCause.VOID) {
            event.setCancelled(true);
            World arena = ensureWorld(config.arenaWorld());
            Location spawn = arena == null ? null
                    : ffaSpawn(arena, ffaModeOf(player));
            if (spawn != null) {
                player.teleport(spawn);
                applyKit(player, ffaModeOf(player));
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDamageByEntity(EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof Player victim)) return;
        Player attacker = null;
        if (event.getDamager() instanceof Player player)
            attacker = player;
        else if (event.getDamager() instanceof Projectile projectile
                && projectile.getShooter() instanceof Player player)
            attacker = player;
        if (attacker == null || attacker.equals(victim)) return;
        Place victimPlace = places.get(victim.getUniqueId());
        Place attackerPlace = places.get(attacker.getUniqueId());
        if (victimPlace == Place.BEDWARS || victimPlace == Place.DUEL
                || attackerPlace == Place.BEDWARS
                || attackerPlace == Place.DUEL)
            return;
        boolean victimIn = victimPlace == Place.FFA;
        boolean attackerIn =
                places.get(attacker.getUniqueId()) == Place.FFA;
        if ((victimIn || attackerIn) && !(victimIn && attackerIn
                && ffaModeOf(victim).equals(ffaModeOf(attacker))))
            event.setCancelled(true);
        if (inProfile(victim) && !victimIn)
            event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        Player player = event.getPlayer();
        if (places.get(player.getUniqueId()) != Place.FFA
                || event.getTo() == null) return;
        var mode = config.ffaMode(ffaModeOf(player));
        var wild = mode == null ? null
                : config.ffaArena(mode.arenaId());
        MinigamesConfig.Bounds bounds = wild == null ? null
                : wild.bounds();
        if (bounds == null) return;
        long now = System.currentTimeMillis();
        Long last = lastBoundsCheck.get(player.getUniqueId());
        if (last != null && now - last < 500) return;
        lastBoundsCheck.put(player.getUniqueId(), now);
        Location to = event.getTo();
        if (!bounds.contains(to.getX(), to.getY(), to.getZ())) {
            World arena = ensureWorld(config.arenaWorld());
            Location spawn = arena == null ? null
                    : ffaSpawn(arena, ffaModeOf(player));
            if (spawn != null) {
                player.teleport(spawn);
                applyKit(player, ffaModeOf(player));
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onInteract(PlayerInteractEvent event) {
        // Bedrock/Geyser clicks can arrive cancelled, handless or
        // itemless (same pattern as the Lite menu item).
        if (event.getHand() != null
                && event.getHand()
                    != org.bukkit.inventory.EquipmentSlot.HAND)
            return;
        Player player = event.getPlayer();
        if (!inLobbyWorld(player)) return;
        String action = lobbyAction(event.getItem());
        if (action == null)
            action = lobbyAction(player.getInventory()
                .getItemInMainHand());
        if (action == null) return;
        event.setCancelled(true);
        long now = System.currentTimeMillis();
        Long last = lastLobbyItemClick.put(player.getUniqueId(), now);
        if (last != null && now - last < 400) return;
        runLobbyAction(player, action);
    }

    private void runLobbyAction(Player player, String action) {
        if (places.get(player.getUniqueId()) == null
                && hasSession(player))
            places.put(player.getUniqueId(), Place.LOBBY);
        switch (action) {
            case "menu" -> { if (menu != null) menu.open(player); }
            case "stats" -> sendStats(player);
            case "leave" -> leaveToSurvival(player);
            default -> { }
        }
    }

    String lobbyAction(ItemStack stack) {
        if (stack == null || !stack.hasItemMeta()) return null;
        return stack.getItemMeta().getPersistentDataContainer().get(
                new NamespacedKey(context.plugin(),
                        "minigames_lobby_item"),
                PersistentDataType.STRING);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;
        if (!inLobbyWorld(player)) return;
        String action = lobbyAction(event.getCurrentItem());
        if (action != null) {
            event.setCancelled(true);
            player.closeInventory();
            runLobbyAction(player, action);
            return;
        }
        if (places.get(player.getUniqueId()) == Place.LOBBY)
            event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDrop(PlayerDropItemEvent event) {
        Place place = placeOf(event.getPlayer());
        if (place == Place.BEDWARS || place == Place.DUEL) return;
        if (inProfile(event.getPlayer())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPickup(EntityPickupItemEvent event) {
        if (event.getEntity() instanceof Player player) {
            Place place = placeOf(player);
            if (place == Place.BEDWARS || place == Place.DUEL)
                return;
            if (inProfile(player)) event.setCancelled(true);
        }
    }

    /** A profile world loading later gets its rules on load,
     *  like the reference onWorldLoad/applyProfileGamerules. */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onWorldLoad(WorldLoadEvent event) {
        String prefix = event.getWorld().getName() + "|";
        appliedWorldRules.removeIf(
                signature -> signature.startsWith(prefix));
        applyWorldRules(event.getWorld());
    }

    /**
     * HungerWeatherSpawn.onCreatureSpawn restored for the whole
     * profile (lobby2, arena and minigames worlds): natural mob
     * spawning never happens in a match/lobby; CUSTOM spawns
     * (shop NPCs, defenders, dragons) stay allowed. The
     * doMobSpawning gamerule states the same rule, this listener
     * covers spawns the gamerule does not (eggs, spawners).
     */
    @EventHandler(priority = EventPriority.HIGH,
            ignoreCancelled = true)
    public void onCreatureSpawn(CreatureSpawnEvent event) {
        if (event.getSpawnReason()
                == CreatureSpawnEvent.SpawnReason.CUSTOM)
            return;
        if (isProfileWorld(event.getEntity().getWorld()))
            event.setCancelled(true);
    }

    /** HungerWeatherSpawn.onWeatherChange: no rain starting in
     *  a profile world (doWeatherCycle is also off there). */
    @EventHandler(priority = EventPriority.HIGH,
            ignoreCancelled = true)
    public void onWeatherChange(WeatherChangeEvent event) {
        if (event.toWeatherState()
                && isProfileWorld(event.getWorld()))
            event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onFood(FoodLevelChangeEvent event) {
        if (event.getEntity() instanceof Player player
                && inProfile(player)) {
            event.setCancelled(true);
            player.setFoodLevel(20);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockBreak(BlockBreakEvent event) {
        Place place = placeOf(event.getPlayer());
        if (place == Place.BEDWARS || place == Place.DUEL) return;
        if (inProfile(event.getPlayer())
                && !(isAdmin(event.getPlayer())
                        && event.getPlayer().getGameMode()
                                == GameMode.CREATIVE))
            event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockPlace(BlockPlaceEvent event) {
        Place place = placeOf(event.getPlayer());
        if (place == Place.BEDWARS || place == Place.DUEL) return;
        if (inProfile(event.getPlayer())
                && !(isAdmin(event.getPlayer())
                        && event.getPlayer().getGameMode()
                                == GameMode.CREATIVE))
            event.setCancelled(true);
    }

    /** Disable: drop state/presence; host journal still owns players. */
    public void shutdown() {
        bedwars.shutdown();
        duel.shutdown();
        for (UUID playerId : List.copyOf(places.keySet())) {
            Player player = Bukkit.getPlayer(playerId);
            if (player != null) clearVisuals(player);
        }
        places.clear();
        ffaModeByPlayer.clear();
        pending.clear();
    }

    List<UUID> activePlayers() {
        return new ArrayList<>(places.keySet());
    }
}
