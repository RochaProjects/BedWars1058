package rocha.minigames;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.GameRule;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.WorldCreator;
import org.bukkit.WorldType;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.Block;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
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
 * Lobby2 + MacePvP on the Lite contracts. This extension is never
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
    enum Place { LOBBY, MACE, BEDWARS, DUEL }

    static final String PROFILE_ID = "bedwarsandminigames";
    static final String MODE_LOBBY = "lobby";
    static final String MODE_MACE = "mace_pvp";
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
    private record Pending(Place target, Runnable onArrival) {}
    private final Map<UUID, Pending> pending = new ConcurrentHashMap<>();
    private final BedrockForms forms;
    private final BedwarsEngine bedwars;
    private final DuelEngine duel;
    private boolean enginesStarted;
    private final Map<UUID, Long> lastBoundsCheck =
            new ConcurrentHashMap<>();
    private MinigamesMenu menu;

    public MinigameService(ExtensionContext context, MinigamesLang lang,
                           MinigamesConfig config, PlayerDataStore data,
                           BedrockForms forms) {
        this.context = context;
        this.lang = lang;
        this.config = config;
        this.data = data;
        this.forms = forms;
        this.bedwars = new BedwarsEngine(context, lang, config, data,
                this, forms);
        this.duel = new DuelEngine(context, lang, config, data, this,
                forms);
        modes.register(new MaceMode(), "mace", "macepvp", "ffa");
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

    private final class MaceMode implements MinigameModes.ModeHandler {
        @Override public String id() { return MODE_MACE; }
        @Override public String labelPt() { return "MacePvP"; }
        @Override public String labelEn() { return "MacePvP"; }
        @Override public Material icon() { return Material.MACE; }
        @Override public boolean playable() { return true; }
        @Override public void enter(Player player) { enterMace(player); }
    }

    void menu(MinigamesMenu menu) { this.menu = menu; }
    public MinigameModes modes() { return modes; }
    public PlayerDataStore.Stats stats(UUID playerId) {
        return data.stats(playerId);
    }
    public int bedwarsPlayerCount() { return bedwars.playerCount(); }
    public int duelPlayerCount() { return duel.playerCount(); }

    public int macePlayerCount() {
        int count = 0;
        for (Place place : places.values())
            if (place == Place.MACE) count++;
        return count;
    }
    public boolean inProfile(Player player) {
        return isProfileWorld(player.getWorld().getName());
    }
    boolean isProfileWorld(String worldName) {
        return worldName != null && config.profileWorlds().stream()
                .anyMatch(worldName::equalsIgnoreCase);
    }
    private boolean inLobbyWorld(Player player) {
        return player.getWorld().getName()
                .equalsIgnoreCase(config.lobbyWorld());
    }
    private boolean inArenaWorld(Player player) {
        return player.getWorld().getName()
                .equalsIgnoreCase(config.arenaWorld());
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
        if (place == Place.MACE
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

    public void enterBedwars(Player player, String arenaId) {
        duel.leaveQueue(player);
        if (placeOf(player) == Place.DUEL) {
            player.sendMessage(lang.tr("duel.busy-self"));
            return;
        }
        ensureInside(player, () -> bedwars.join(player, arenaId));
    }

    public void enterDuel(Player player) {
        bedwars.leaveQueue(player);
        ensureInside(player, () -> duel.openSelector(player));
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
        bedwars.leaveQueue(player);
        duel.leaveQueue(player);
        if (placeOf(player) == Place.BEDWARS
                || placeOf(player) == Place.DUEL) {
            player.sendMessage(lang.tr("bedwars.busy-self"));
            return;
        }
        if (places.get(player.getUniqueId()) == Place.MACE
                && inArenaWorld(player)) {
            player.sendMessage(lang.tr("lobby.already"));
            return;
        }
        if (inProfile(player) && hasSession(player)) {
            startMace(player);
            return;
        }
        enterContext(player, Place.MACE);
    }

    private boolean hasSession(Player player) {
        ContextSessionApi sessions = context.sessions();
        return sessions != null && sessions.currentSession(
                player.getUniqueId()).isPresent();
    }

    private void enterContext(Player player, Place target) {
        enterContext(player, target, null);
    }

    private void enterContext(Player player, Place target,
                              Runnable onArrival) {
        ContextSessionApi sessions = context.sessions();
        if (sessions == null || context.presence() == null) {
            player.sendMessage(lang.tr("lobby.unavailable"));
            return;
        }
        ensureWorlds();
        String modeId = target == Place.MACE ? MODE_MACE : MODE_LOBBY;
        var result = sessions.enterContext(player, PROFILE_ID, modeId);
        switch (result) {
            case STARTED, ALREADY_INSIDE -> {
                pending.put(player.getUniqueId(),
                        new Pending(target, onArrival));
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
            } else if (target == Place.MACE) startMace(player);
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
        bedwars.detachForSurvival(player);
        duel.leave(player, false);
        var result = sessions.exitContext(player);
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
        if (place == Place.MACE) {
            backToLobby(player);
            player.sendMessage(lang.tr("leave.lobby"));
            return;
        }
        leaveToSurvival(player);
    }

    void backToLobby(Player player) {
        World lobby = ensureWorld(config.lobbyWorld(), true);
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
        enterMace(player);
    }

    // ---- lobby / match state ----

    void applyLobby(Player player) {
        places.put(player.getUniqueId(), Place.LOBBY);
        changeMode(player, MODE_LOBBY);
        clearMinigameInventory(player);
        PlayerInventory inventory = player.getInventory();
        inventory.setItem(0, lobbyItem(Material.COMPASS, "menu",
                "lobby.item-menu", "lobby.item-menu-lore"));
        inventory.setItem(2, lobbyItem(Material.RED_BED, "bedwars",
                "lobby.item-bedwars", "lobby.item-bedwars-lore"));
        inventory.setItem(4, lobbyItem(Material.MACE, "mace",
                "lobby.item-mace", "lobby.item-mace-lore"));
        inventory.setItem(6, lobbyItem(Material.IRON_SWORD, "duel",
                "lobby.item-duel", "lobby.item-duel-lore"));
        inventory.setItem(8, lobbyItem(Material.OAK_DOOR, "leave",
                "lobby.item-leave", "lobby.item-leave-lore"));
        inventory.setHeldItemSlot(0);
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

    private void startMace(Player player) {
        World arena = ensureWorld(config.arenaWorld(), false);
        Location spawn = arena == null ? null : maceSpawn(arena);
        if (spawn == null) {
            player.sendMessage(lang.tr("mace.arena-unavailable"));
            if (inProfile(player)) backToLobby(player);
            return;
        }
        boolean firstEntry = places.get(player.getUniqueId())
                != Place.MACE;
        places.put(player.getUniqueId(), Place.MACE);
        if (!player.teleport(spawn)) {
            places.put(player.getUniqueId(), Place.LOBBY);
            player.sendMessage(lang.tr("mace.arena-unavailable"));
            return;
        }
        changeMode(player, MODE_MACE);
        applyKit(player);
        refreshVisuals(player);
        if (firstEntry) {
            data.recordGame(player.getUniqueId());
            player.sendMessage(lang.tr("mace.entered"));
            announceJoin(player);
        }
    }

    private void announceJoin(Player player) {
        if (!config.announceJoin()) return;
        String text = MinigamesLang.plain(lang.tr("mace.announce",
                "player", player.getName()))
                .replace("[Entrar]", "").replace("[Join]", "").trim();
        String button = lang.portuguese() ? "[Entrar]" : "[Join]";
        Component message = Component.text(text + " ",
                        NamedTextColor.GRAY)
                .append(Component.text(button, NamedTextColor.GREEN)
                        .clickEvent(ClickEvent.runCommand(
                                "/minigames macepvp")));
        for (Player viewer : Bukkit.getOnlinePlayers()) {
            // Match interior does not receive the global announce.
            if (places.get(viewer.getUniqueId()) == Place.MACE)
                continue;
            viewer.sendMessage(message);
        }
    }

    private void applyKit(Player player) {
        clearMinigameInventory(player);
        if (!applySavedKit(player)) applyDefaultKit(player);
        player.setGameMode(GameMode.SURVIVAL);
        heal(player);
        player.setNoDamageTicks(60);
    }

    private boolean applySavedKit(Player player) {
        File file = config.kitFile();
        if (!file.isFile()) return false;
        YamlConfiguration kits = YamlConfiguration.loadConfiguration(file);
        List<?> contents = kits.getList("kits." + MODE_MACE + ".contents");
        if (contents == null || contents.isEmpty()) return false;
        PlayerInventory inventory = player.getInventory();
        inventory.setContents(toItems(contents,
                inventory.getContents().length));
        List<?> armor = kits.getList("kits." + MODE_MACE + ".armor");
        if (armor != null)
            inventory.setArmorContents(toItems(armor, 4));
        ItemStack offhand = kits.getItemStack(
                "kits." + MODE_MACE + ".offhand");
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

    private void applyDefaultKit(Player player) {
        PlayerInventory inventory = player.getInventory();
        inventory.setHelmet(armor(Material.NETHERITE_HELMET));
        inventory.setChestplate(armor(Material.NETHERITE_CHESTPLATE));
        inventory.setLeggings(armor(Material.NETHERITE_LEGGINGS));
        inventory.setBoots(armor(Material.NETHERITE_BOOTS));
        ItemStack mace = new ItemStack(Material.MACE);
        mace.addEnchantment(Enchantment.DENSITY, 2);
        mace.addEnchantment(Enchantment.UNBREAKING, 3);
        inventory.setItem(0, mace);
        inventory.setItem(1, new ItemStack(Material.WIND_CHARGE, 16));
        inventory.setItem(2, new ItemStack(Material.GOLDEN_APPLE, 8));
        inventory.setItem(3, new ItemStack(Material.ENDER_PEARL, 4));
        inventory.setItem(4, new ItemStack(Material.COOKED_BEEF, 16));
        inventory.setItemInOffHand(new ItemStack(Material.SHIELD));
    }

    private ItemStack armor(Material material) {
        ItemStack stack = new ItemStack(material);
        stack.addEnchantment(Enchantment.PROTECTION, 2);
        stack.addEnchantment(Enchantment.UNBREAKING, 3);
        return stack;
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
            context.presence().setSidebar(player, SidebarContent.of(
                    lang.raw("pt-BR", "sidebar.lobby-title", tokens),
                    lang.raw("en-US", "sidebar.lobby-title", tokens),
                    lang.rawList("pt-BR", "sidebar.lobby-lines", tokens),
                    lang.rawList("en-US", "sidebar.lobby-lines",
                            tokens)));
        } else {
            context.presence().setPresence(player,
                    PresenceContext.match("macepvp", "MacePvP",
                            "MacePvP", PresenceTeam.of("ffa", "MacePvP",
                                    NamedTextColor.GOLD)));
            context.presence().setSidebar(player, SidebarContent.of(
                    lang.raw("pt-BR", "sidebar.mace-title", tokens),
                    lang.raw("en-US", "sidebar.mace-title", tokens),
                    lang.rawList("pt-BR", "sidebar.mace-lines", tokens),
                    lang.rawList("en-US", "sidebar.mace-lines", tokens)));
        }
        ContextSessionApi sessions = context.sessions();
        if (sessions != null && config.visualLevelBar())
            sessions.showVisualLevel(player, stats.progress(),
                    stats.level());
    }

    void clearVisuals(Player player) {
        if (context.presence() != null) {
            context.presence().clearPresence(player);
            context.presence().clearSidebar(player);
        }
        ContextSessionApi sessions = context.sessions();
        if (sessions != null) sessions.clearVisualLevel(player);
    }

    // ---- worlds: reuse existing, create playable default ----

    void ensureWorlds() {
        ensureWorld(config.lobbyWorld(), true);
        ensureWorld(config.arenaWorld(), false);
        if (!enginesStarted) {
            enginesStarted = true;
            bedwars.start();
            duel.start();
        } else {
            bedwars.ensureArenas();
            duel.ensureArenas();
        }
    }

    /** Loads/creates a world without building a default platform. */
    World ensureWorldRaw(String name) {
        World world = Bukkit.getWorld(name);
        if (world != null) {
            applyGamerules(world, false);
            return world;
        }
        WorldCreator creator = new WorldCreator(name)
                .type(WorldType.FLAT)
                .generateStructures(false);
        world = creator.createWorld();
        if (world != null) applyGamerules(world, false);
        return world;
    }

    World ensureWorld(String name, boolean lobby) {
        World world = Bukkit.getWorld(name);
        if (world != null) {
            applyGamerules(world, lobby);
            return world;
        }
        File folder = new File(Bukkit.getWorldContainer(), name);
        boolean existed = new File(folder, "level.dat").isFile();
        WorldCreator creator = new WorldCreator(name)
                .type(WorldType.FLAT)
                .generateStructures(false);
        world = creator.createWorld();
        if (world == null) return null;
        applyGamerules(world, lobby);
        if (!existed) buildDefaultPlatform(world, lobby);
        return world;
    }

    private void applyGamerules(World world, boolean lobby) {
        world.setGameRule(GameRule.DO_DAYLIGHT_CYCLE, false);
        world.setGameRule(GameRule.DO_WEATHER_CYCLE, false);
        world.setGameRule(GameRule.ANNOUNCE_ADVANCEMENTS, false);
        world.setGameRule(GameRule.DO_IMMEDIATE_RESPAWN, true);
        world.setTime(6000L);
        world.setStorm(false);
        world.setThundering(false);
        world.setPVP(!lobby);
    }

    /** Only for a world we just created; never edits an owner world. */
    private void buildDefaultPlatform(World world, boolean lobby) {
        int radius = lobby ? 12 : 24;
        int y = 64;
        Material floor = lobby ? Material.STONE_BRICKS
                : Material.SMOOTH_STONE;
        for (int x = -radius; x <= radius; x++)
            for (int z = -radius; z <= radius; z++) {
                world.getBlockAt(x, y, z).setType(floor, false);
                if (!lobby && (Math.abs(x) == radius
                        || Math.abs(z) == radius))
                    for (int wall = 1; wall <= 3; wall++)
                        world.getBlockAt(x, y + wall, z)
                                .setType(Material.GLASS, false);
            }
        world.setSpawnLocation(0, y + 1, 0);
        if (!lobby && config.maceSpawns().isEmpty()) {
            int[][] offsets = {{-16, -16}, {16, -16}, {-16, 16},
                    {16, 16}, {0, -18}, {0, 18}, {-18, 0}, {18, 0}};
            for (int i = 0; i < offsets.length; i++)
                config.saveMaceSpawn(i + 1, new MinigamesConfig.Point(
                        offsets[i][0] + 0.5, y + 1, offsets[i][1] + 0.5,
                        0f, 0f));
        }
        context.logger().info("Mundo " + world.getName()
                + " criado com plataforma padrao jogavel.");
    }

    Location lobbySpawn(World lobby) {
        MinigamesConfig.Point point = config.lobbySpawn();
        if (point != null) return new Location(lobby, point.x(),
                point.y(), point.z(), point.yaw(), point.pitch());
        Location spawn = lobby.getSpawnLocation();
        return spawn.clone().add(0.5, 0, 0.5);
    }

    Location maceSpawn(World arena) {
        List<MinigamesConfig.Point> spawns = config.maceSpawns();
        if (!spawns.isEmpty()) {
            MinigamesConfig.Point point = spawns.get(
                    ThreadLocalRandom.current().nextInt(spawns.size()));
            Location location = new Location(arena, point.x(), point.y(),
                    point.z(), point.yaw(), point.pitch());
            return safeSpawn(location);
        }
        return safeSpawn(arena.getSpawnLocation().clone().add(0.5, 0,
                0.5));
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
        File file = new File(context.dataFolder(), "kits.yml");
        YamlConfiguration kits = YamlConfiguration.loadConfiguration(file);
        String base = "kits." + MODE_MACE;
        kits.set(base + ".contents", Arrays.asList(
                player.getInventory().getContents()));
        kits.set(base + ".armor", Arrays.asList(
                player.getInventory().getArmorContents()));
        kits.set(base + ".offhand",
                player.getInventory().getItemInOffHand());
        try {
            context.dataFolder().mkdirs();
            kits.save(file);
            player.sendMessage(lang.tr("admin.kit-saved"));
        } catch (Exception ex) {
            player.sendMessage(lang.tr("lobby.unavailable"));
        }
    }

    public void adminSaveDuelKit(Player player) {
        duel.adminSaveKit(player);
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
        if (place != Place.MACE) {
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
                && places.get(killer.getUniqueId()) == Place.MACE) {
            data.recordKill(killer.getUniqueId(), config.killLevelXp());
            ContextSessionApi sessions = context.sessions();
            if (sessions != null && config.killRewardCents() > 0)
                sessions.rewardMoney(killer.getUniqueId(),
                        config.killRewardCents(), "macepvp-kill",
                        PlayerDataStore.killRewardKey(
                                victim.getUniqueId(),
                                victimStats.deaths()));
            killer.sendMessage(lang.tr("mace.kill",
                    "player", victim.getName(),
                    "coins", Long.toString(
                            config.killRewardCents() / 100),
                    "xp", Integer.toString(config.killLevelXp())));
            refreshVisuals(killer);
            victim.sendMessage(lang.tr("mace.death",
                    "player", killer.getName()));
        } else {
            victim.sendMessage(lang.tr("mace.death-generic"));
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
        World world = ensureWorld(place == Place.MACE
                ? config.arenaWorld() : config.lobbyWorld(),
                place != Place.MACE);
        if (world != null)
            event.setRespawnLocation(place == Place.MACE
                    ? maceSpawn(world) : lobbySpawn(world));
        later(player, 2, () -> {
            if (!player.isOnline()) return;
            if (places.get(player.getUniqueId()) == Place.MACE) {
                applyKit(player);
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
            Place was = places.remove(player.getUniqueId());
            if (was == Place.BEDWARS) bedwars.detachForSurvival(player);
            if (was == Place.DUEL) duel.leave(player, false);
            if (was != null
                    || isProfileWorld(event.getFrom().getName()))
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
            } else if (place == Place.MACE
                    && inArenaWorld(player)) {
                refreshVisuals(player);
            } else if (inLobbyWorld(player)) {
                applyLobby(player);
            } else if (inArenaWorld(player)) {
                startMace(player);
            }
        });
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        Place place = places.remove(player.getUniqueId());
        pending.remove(player.getUniqueId());
        if (place == Place.BEDWARS) bedwars.onQuit(player);
        if (place == Place.DUEL) duel.onQuit(player);
        if (place == Place.MACE
                && config.rejoinWindowSeconds() > 0)
            data.markDisconnectedInMatch(player.getUniqueId(), MODE_MACE,
                    System.currentTimeMillis()
                            + config.rejoinWindowSeconds() * 1000L);
        // Host clears presence on quit and replays the journal on
        // join, returning the player to survival with the snapshot.
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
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
        if (place == Place.MACE
                && event.getCause() == EntityDamageEvent.DamageCause.VOID) {
            event.setCancelled(true);
            World arena = ensureWorld(config.arenaWorld(), false);
            if (arena != null) {
                player.teleport(maceSpawn(arena));
                applyKit(player);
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
        boolean victimIn = victimPlace == Place.MACE;
        boolean attackerIn =
                places.get(attacker.getUniqueId()) == Place.MACE;
        if ((victimIn || attackerIn) && !(victimIn && attackerIn))
            event.setCancelled(true);
        if (inProfile(victim) && !victimIn)
            event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        Player player = event.getPlayer();
        if (places.get(player.getUniqueId()) != Place.MACE
                || event.getTo() == null) return;
        MinigamesConfig.Bounds bounds = config.maceBounds();
        if (bounds == null) return;
        long now = System.currentTimeMillis();
        Long last = lastBoundsCheck.get(player.getUniqueId());
        if (last != null && now - last < 500) return;
        lastBoundsCheck.put(player.getUniqueId(), now);
        Location to = event.getTo();
        if (!bounds.contains(to.getX(), to.getY(), to.getZ())) {
            World arena = ensureWorld(config.arenaWorld(), false);
            if (arena != null) {
                player.teleport(maceSpawn(arena));
                applyKit(player);
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onInteract(PlayerInteractEvent event) {
        Player player = event.getPlayer();
        if (places.get(player.getUniqueId()) != Place.LOBBY) return;
        String action = lobbyAction(event.getItem());
        if (action == null) return;
        event.setCancelled(true);
        switch (action) {
            case "menu" -> { if (menu != null) menu.open(player); }
            case "mace" -> enterMace(player);
            case "bedwars" -> enterBedwars(player, null);
            case "duel" -> enterDuel(player);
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
        if (event.getWhoClicked() instanceof Player player
                && places.get(player.getUniqueId()) == Place.LOBBY)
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
        pending.clear();
    }

    List<UUID> activePlayers() {
        return new ArrayList<>(places.keySet());
    }
}
