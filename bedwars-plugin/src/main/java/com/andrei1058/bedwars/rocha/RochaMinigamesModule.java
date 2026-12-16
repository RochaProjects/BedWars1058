package com.andrei1058.bedwars.rocha;

import com.andrei1058.bedwars.BedWars;
import com.andrei1058.bedwars.GameRuleCompat;
import com.andrei1058.bedwars.arena.Arena;
import com.andrei1058.bedwars.arena.ReJoin;
import com.andrei1058.bedwars.api.arena.GameState;
import com.andrei1058.bedwars.api.arena.IArena;
import com.andrei1058.bedwars.api.events.server.ArenaDisableEvent;
import com.andrei1058.bedwars.api.events.server.ArenaEnableEvent;
import com.andrei1058.bedwars.api.events.player.PlayerJoinArenaEvent;
import com.andrei1058.bedwars.api.events.player.PlayerLeaveArenaEvent;
import com.andrei1058.bedwars.api.events.gameplay.GameStateChangeEvent;
import com.andrei1058.bedwars.levels.internal.PlayerLevel;
import com.andrei1058.bedwars.maprestore.internal.InternalAdapter;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.world.WorldLoadEvent;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.io.File;
import java.io.IOException;
import java.util.zip.ZipFile;
import java.util.stream.Collectors;

public final class RochaMinigamesModule implements CommandExecutor, TabCompleter, Listener, Consumer<Object>, AutoCloseable {
    private final JavaPlugin plugin;
    private boolean enabled;
    private boolean registeredWithAura;
    private Object auraContext;
    private BedWarsDialogBridge dialogs;
    FfaMinigamesModule ffa;
    DuelMinigamesModule duel;
    private BedrockSidebarHud bedrockHud;
    private CombatVoteManager combatVotes;
    private BedrockFormsManager bedrockForms;
    private MinigameVisuals visuals;
    private final QueueTracker queueTracker = new QueueTracker();
    final Map<String, BedWarsMap> bedWarsMaps = new LinkedHashMap<>();
    private final Map<String, Set<UUID>> pendingBedWars = new LinkedHashMap<>();
    private final Map<String, BukkitTask> pendingJoinTimeouts = new LinkedHashMap<>();
    private final Map<String, BukkitTask> idleArenaUnloads = new LinkedHashMap<>();
    private final Set<String> profileWorldNames = new LinkedHashSet<>();
    private final Map<UUID, float[]> vanillaXpBackup = new HashMap<>();
    private BukkitTask xpBarTask;

    public RochaMinigamesModule(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    public void enable() {
        PluginCommand command = plugin.getCommand("rmg");
        if (command == null) {
            throw new IllegalStateException("Comando rmg ausente no plugin.yml.");
        }
        command.setExecutor(this);
        command.setTabCompleter(this);
        PluginCommand entrar = plugin.getCommand("entrar");
        if (entrar != null) {
            entrar.setExecutor(this);
            entrar.setTabCompleter(this);
        }
        PluginCommand voto = plugin.getCommand("voto");
        if (voto != null) {
            voto.setExecutor(this);
        }
        for (String duelCommand : List.of("aceitar", "recusar")) {
            PluginCommand duelCmd = plugin.getCommand(duelCommand);
            if (duelCmd != null) duelCmd.setExecutor(this);
        }
        Bukkit.getPluginManager().registerEvents(this, plugin);
        if (BedWars.config.getYml().getBoolean("minigames.dialogs.enabled", false)) {
            dialogs = new BedWarsDialogBridge(plugin);
            dialogs.enable();
        }
        loadBedWarsMaps();
        ffa = new FfaMinigamesModule(plugin, queueTracker);
        ffa.enable();
        duel = new DuelMinigamesModule(plugin, ffa, queueTracker);
        duel.enable();
        ffa.setDuelModule(duel);
        queueTracker.setExtraAudience(this::isGlobalAudience);
        enabled = true;
        if (registeredWithAura && auraContext != null) registerBedWarsProfile(auraContext, null);
        scheduleStartupWorldUnloads();
        synchronizeLobbySpawn(Bukkit.getWorld(BedWars.config.getLobbyWorldName()));
        applyProfileGamerules();
        xpBarTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tickProfileXpBar, 20L, 20L);
        bedrockHud = new BedrockSidebarHud(plugin, this);
        bedrockHud.enable();
        combatVotes = new CombatVoteManager(plugin);
        combatVotes.enable();
        bedrockForms = new BedrockFormsManager(plugin, this);
        bedrockForms.enable();
        visuals = new MinigameVisuals(plugin);
        visuals.enable();
        plugin.getLogger().info("Modulo RochaMinigames iniciado; seletor BedWars/FFA integrado.");
    }

    public boolean registerWithAura() {
        Plugin aura = Bukkit.getPluginManager().getPlugin("AuraEssentials");
        if (aura == null || !aura.isEnabled()) {
            plugin.getLogger().info("AuraEssentials ausente; RochaMinigames sera iniciado pelo BedWars.");
            return false;
        }
        try {
            Object extensionManager = aura.getClass().getMethod("getExtensionManager").invoke(aura);
            Method register = extensionManager.getClass().getMethod(
                    "registerEmbeddedExtension",
                    Plugin.class, String.class, String.class, String.class, String.class,
                    String.class, String.class, Consumer.class, AutoCloseable.class
            );
            Object result = register.invoke(extensionManager, plugin, "rocha-minigames",
                    "Rocha Minigames", "1.0.0", "rocha", "Rocha", "pt-BR", this, this);
            if (!Boolean.TRUE.equals(result)) {
                throw new IllegalStateException("Aura recusou o registro da extensao RochaMinigames.");
            }
            registeredWithAura = true;
            return true;
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException("AuraEssentials nao oferece a API de extensoes embutidas esperada.", ex);
        }
    }

    public boolean isRegisteredWithAura() {
        return registeredWithAura;
    }

    public boolean openUpgradesDialog(Player player) {
        return dialogs != null && dialogs.openUpgrades(player);
    }

    public boolean openMinigamesMenu(Player player) {
        if (!enabled) return false;
        openArenaMenu(player);
        return true;
    }

    public void unregisterFromAura() {
        if (!registeredWithAura) {
            return;
        }
        Plugin aura = Bukkit.getPluginManager().getPlugin("AuraEssentials");
        try {
            if (aura == null || !aura.isEnabled()) {
                registeredWithAura = false;
                return;
            }
            Object extensionManager = aura.getClass().getMethod("getExtensionManager").invoke(aura);
            Method unregister = extensionManager.getClass().getMethod(
                    "unregisterEmbeddedExtension", Plugin.class, String.class
            );
            Object result = unregister.invoke(extensionManager, plugin, "rocha-minigames");
            if (!Boolean.TRUE.equals(result)) {
                throw new IllegalStateException("Aura nao confirmou o desligamento da extensao RochaMinigames.");
            }
            registeredWithAura = false;
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException("Falha ao desligar a extensao RochaMinigames do Aura.", ex);
        } finally {
            close();
        }
    }

    @Override
    public void accept(Object auraContext) {
        if (auraContext == null) {
            throw new IllegalArgumentException("Aura extension context must not be null.");
        }
        this.auraContext = auraContext;
        registerBedWarsProfile(auraContext, null);
        enable();
    }

    @EventHandler
    public void onLobbyWorldLoad(WorldLoadEvent event) {
        synchronizeLobbySpawn(event.getWorld());
        if (enabled && profileWorldNames.contains(normalize(event.getWorld().getName()))) {
            applyProfileGamerules(event.getWorld());
        }
        if (enabled && bedWarsMaps.containsKey(normalize(event.getWorld().getName()))
                && BedWars.getAPI().getArenaUtil().getArenaByName(event.getWorld().getName()) == null) {
            scheduleOrphanWorldUnload(event.getWorld().getName());
        }
    }

    private void synchronizeLobbySpawn(World world) {
        String lobbyWorld = BedWars.config.getLobbyWorldName();
        if (world == null || lobbyWorld == null || lobbyWorld.isBlank()
                || !lobbyWorld.equalsIgnoreCase(world.getName())) {
            return;
        }

        Location lobbySpawn = BedWars.config.getConfigLoc("lobbyLoc");
        if (lobbySpawn == null || (lobbySpawn.getWorld() != null
                && !world.getName().equalsIgnoreCase(lobbySpawn.getWorld().getName()))) {
            plugin.getLogger().severe("Nao foi possivel definir o spawn do lobby BedWars: "
                    + "lobbyLoc invalido ou aponta para outro mundo.");
            return;
        }

        int x = lobbySpawn.getBlockX();
        int y = lobbySpawn.getBlockY();
        int z = lobbySpawn.getBlockZ();
        if (!world.setSpawnLocation(x, y, z)) {
            plugin.getLogger().severe("O servidor recusou o spawn do lobby BedWars em "
                    + world.getName() + " (" + x + ", " + y + ", " + z + ").");
            return;
        }

        Bukkit.getScheduler().runTask(plugin, () -> {
            if (!enabled || Bukkit.getWorld(world.getName()) != world) return;
            if (!world.setSpawnLocation(x, y, z)) {
                plugin.getLogger().severe("O servidor recusou o spawn do lobby BedWars em "
                        + world.getName() + " (" + x + ", " + y + ", " + z + ").");
                return;
            }
            world.save();
            plugin.getLogger().info("Spawn do lobby BedWars definido em "
                    + world.getName() + " (" + x + ", " + y + ", " + z + ").");
        });
    }

    private void refreshBedWarsProfile(String excludedWorldName) {
        if (!enabled || !registeredWithAura || auraContext == null) return;
        registerBedWarsProfile(auraContext, excludedWorldName);
    }

    private void registerBedWarsProfile(Object auraContext, String excludedWorldName) {
        String lobbyWorld = BedWars.config.getLobbyWorldName();
        if (lobbyWorld == null || lobbyWorld.isBlank()) {
            throw new IllegalStateException("Nao foi possivel registrar o perfil BedWars sem um mundo de lobby.");
        }

        Set<String> profileWorlds = new LinkedHashSet<>();
        profileWorlds.add(lobbyWorld);
        for (String arenaName : configuredBedWarsArenaNames()) {
            if (excludedWorldName == null || !excludedWorldName.equalsIgnoreCase(arenaName)) {
                profileWorlds.add(arenaName);
            }
        }
        for (IArena arena : BedWars.getAPI().getArenaUtil().getArenas()) {
            String worldName = arena.getWorldName();
            if (worldName != null && !worldName.isBlank()
                    && (excludedWorldName == null || !excludedWorldName.equalsIgnoreCase(worldName))) {
                profileWorlds.add(worldName);
            }
        }
        String ffaWorld = ffa == null
                ? BedWars.config.getYml().getString("minigames.ffa.world", "minigames")
                : ffa.getWorldName();
        if (ffaWorld != null && !ffaWorld.isBlank()
                && !ffaWorld.equalsIgnoreCase(lobbyWorld)) {
            profileWorlds.add(ffaWorld);
        }
        profileWorldNames.clear();
        for (String worldName : profileWorlds) profileWorldNames.add(normalize(worldName));
        applyProfileGamerules();
        Map<String, File> backupSources = new LinkedHashMap<>();
        for (String worldName : profileWorlds) {
            if (hasValidWorldBackup(worldName)) {
                backupSources.put(worldName, new File(InternalAdapter.backupFolder, worldName + ".zip"));
            }
        }

        try {
            Class<?> contextApi = Class.forName("com.rogih.kingdoms.extensions.api.AuraExtensionContext",
                    false, auraContext.getClass().getClassLoader());
            Method register = contextApi.getMethod(
                    "registerWorldProfile", String.class, String.class, String.class,
                    java.util.Collection.class, java.util.Collection.class, Map.class);
            Object profile = register.invoke(auraContext, "bedwarsandminigames",
                    "BedWars & Minigames", lobbyWorld, profileWorlds,
                    List.of("bw", "bedwars", "bedwars1058", "bw1058", "rmg", "entrar", "reconectar",
                            "help", "sair", "dialogclick", "gui", "g", "global", "l", "local",
                            "aceitar", "recusar"),
                    backupSources);
            if (profile == null) {
                throw new IllegalStateException("Aura nao retornou o perfil BedWarsAndMinigames registrado.");
            }
            plugin.getLogger().info("Perfil BedWarsAndMinigames registrado: entrada "
                    + lobbyWorld + ", mundos " + profileWorlds + ".");
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException("AuraEssentials nao oferece o registro de perfis de mundo esperado.", ex);
        }
    }

    private void applyProfileGamerules() {
        for (World world : Bukkit.getWorlds()) {
            if (profileWorldNames.contains(normalize(world.getName()))) {
                applyProfileGamerules(world);
            }
        }
    }

    private void applyProfileGamerules(World world) {
        GameRuleCompat.set(world, "announceAdvancements", false);
        GameRuleCompat.set(world, "doDaylightCycle", false);
        GameRuleCompat.set(world, "doWeatherCycle", false);
        // Sem isso, um mundo salvo de noite fica congelado na noite para
        // sempre (doDaylightCycle=false so congela o horario atual).
        world.setTime(6000L);
        world.setStorm(false);
        world.setThundering(false);
    }

    private boolean hasValidWorldBackup(String worldName) {
        File backupFolder = InternalAdapter.backupFolder;
        if (backupFolder == null) return false;
        File backup = new File(backupFolder, worldName + ".zip");
        if (!backup.isFile() || backup.length() == 0L) return false;
        try (ZipFile zip = new ZipFile(backup)) {
            return zip.size() > 0;
        } catch (IOException ex) {
            plugin.getLogger().warning("Cache BedWars invalido para o mundo " + worldName
                    + "; o mundo continuara no backup global: " + ex.getMessage());
            return false;
        }
    }

    @Override
    public void close() {
        disable();
        auraContext = null;
    }

    public void disable() {
        if (!enabled) {
            return;
        }
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (player.getOpenInventory().getTopInventory().getHolder() instanceof ArenaMenu) {
                player.closeInventory();
            }
        }
        if (xpBarTask != null) {
            xpBarTask.cancel();
            xpBarTask = null;
        }
        vanillaXpBackup.clear();
        if (bedrockHud != null) {
            bedrockHud.disable();
            bedrockHud = null;
        }
        if (combatVotes != null) {
            combatVotes.close();
            combatVotes = null;
        }
        for (BukkitTask task : pendingJoinTimeouts.values()) task.cancel();
        pendingJoinTimeouts.clear();
        for (BukkitTask task : idleArenaUnloads.values()) task.cancel();
        idleArenaUnloads.clear();
        if (duel != null) {
            duel.close();
            duel = null;
        }
        if (ffa != null) {
            ffa.close();
            ffa = null;
        }
        if (dialogs != null) {
            dialogs.close();
            dialogs = null;
        }
        if (bedrockForms != null) {
            bedrockForms.close();
            bedrockForms = null;
        }
        if (visuals != null) {
            visuals.close();
            visuals = null;
        }
        org.bukkit.event.HandlerList.unregisterAll(this);
        enabled = false;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (command.getName().equalsIgnoreCase("entrar")) {
            return handleEntrar(sender, args);
        }
        if (command.getName().equalsIgnoreCase("voto")) {
            if (sender instanceof Player && combatVotes != null) {
                combatVotes.openMenu((Player) sender);
            } else {
                sender.sendMessage("§cEste comando só pode ser usado por um jogador.");
            }
            return true;
        }
        if (command.getName().equalsIgnoreCase("aceitar") || command.getName().equalsIgnoreCase("recusar")) {
            if (!(sender instanceof Player)) {
                sender.sendMessage("§cEste comando só pode ser usado por um jogador.");
                return true;
            }
            Player player = (Player) sender;
            if (duel == null) {
                player.sendMessage("§cO modo de duelo está desativado.");
                return true;
            }
            if (command.getName().equalsIgnoreCase("aceitar")) duel.acceptInvite(player);
            else duel.declineInvite(player);
            return true;
        }
        String subcommand = args.length == 0 ? "menu" : args[0].toLowerCase(Locale.ROOT);
        if (subcommand.equals("test")) {
            return openTestDialog(sender, args);
        }
        if (subcommand.equals("bedwars") || subcommand.equals("bw")) {
            if (sender instanceof Player) {
                openBedWarsMenu((Player) sender);
            } else {
                sender.sendMessage("Este menu só pode ser aberto por um jogador.");
            }
            return true;
        }
        if (subcommand.equals("modo")) {
            if (!(sender instanceof Player)) {
                sender.sendMessage("Este comando só pode ser usado por um jogador.");
                return true;
            }
            if (args.length != 2) {
                sender.sendMessage("§eUso: /rmg modo <modo-ffa>");
                return true;
            }
            if (ffa == null) {
                sender.sendMessage("§cO módulo FFA não está disponível.");
                return true;
            }
            openModeChoice((Player) sender, args[1]);
            return true;
        }
        if (subcommand.equals("joinmode") || subcommand.equals("quickjoin")) {
            if (!(sender instanceof Player)) {
                sender.sendMessage("Este comando só pode ser usado por um jogador.");
                return true;
            }
            if (args.length != 2) {
                sender.sendMessage("§eUso: /rmg joinmode <modo-ffa>");
                return true;
            }
            if (ffa == null) {
                sender.sendMessage("§cO módulo FFA não está disponível.");
                return true;
            }
            joinQueueFromAnywhere((Player) sender, () -> {
                if (ffa != null) ffa.joinMode((Player) sender, args[1]);
            });
            return true;
        }
        if (subcommand.equals("sair") || subcommand.equals("leave")) {
            if (sender instanceof Player) {
                Player player = (Player) sender;
                boolean left = duel != null && duel.leaveAny(player, true);
                if (!left && (ffa == null || !ffa.leaveAny(player, true))) {
                    player.sendMessage("§cVocê não está em uma partida de Minigames.");
                }
            } else {
                sender.sendMessage("Este comando só pode ser usado por um jogador.");
            }
            return true;
        }
        if (subcommand.equals("join")) {
            if (!(sender instanceof Player)) {
                sender.sendMessage("Este comando só pode ser usado por um jogador.");
                return true;
            }
            Player player = (Player) sender;
            if (args.length < 3) {
                player.sendMessage("§eUso: /rmg join <bedwars|modo-ffa> <mapa>");
                return true;
            }
            if (args[1].equalsIgnoreCase("bedwars")) {
                requestBedWarsArena(player, args[2]);
            } else if (ffa != null) {
                joinQueueFromAnywhere(player, () -> {
                    if (ffa != null) ffa.join(player, args[1], args[2]);
                });
            }
            return true;
        }
        if (List.of("savekit", "setspawn", "tp", "reload", "list").contains(subcommand)) {
            return handleAdminCommand(sender, subcommand, args);
        }
        if (!subcommand.equals("menu") && !subcommand.equals("abrir")) {
            sender.sendMessage("§eUso: /rmg [menu|bedwars|joinmode|sair|join|savekit|setspawn|tp|reload|list]");
            return true;
        }
        if (!(sender instanceof Player)) {
            sender.sendMessage("Este menu so pode ser aberto por um jogador.");
            return true;
        }
        openArenaMenu((Player) sender);
        return true;
    }

    private boolean handleAdminCommand(CommandSender sender, String subcommand, String[] args) {
        if (!(sender instanceof Player)) {
            sender.sendMessage("Este comando só pode ser usado por um jogador.");
            return true;
        }
        Player player = (Player) sender;
        if (!player.isOp()) {
            player.sendMessage("§cSomente operadores podem usar esse comando.");
            return true;
        }
        if (ffa == null) {
            player.sendMessage("§cO módulo FFA não está disponível.");
            return true;
        }
        switch (subcommand) {
            case "savekit":
                if (args.length != 2) player.sendMessage("§eUso: /rmg savekit <modo>");
                else ffa.saveKit(player, args[1]);
                break;
            case "setspawn":
                if (args.length != 3) player.sendMessage("§eUso: /rmg setspawn <modo> <1-10>");
                else {
                    try {
                        ffa.setSpawn(player, args[1], Integer.parseInt(args[2]));
                    } catch (NumberFormatException exception) {
                        player.sendMessage("§cO índice do spawn deve ser um número de 1 a 10.");
                    }
                }
                break;
            case "tp":
                if (args.length != 2) player.sendMessage("§eUso: /rmg tp <mapa-ffa>");
                else ffa.teleportToArena(player, args[1]);
                break;
            case "reload":
                ffa.reload(player);
                break;
            case "list":
                player.sendMessage("§eModos FFA:");
                for (FfaMinigamesModule.MiniMode mode : ffa.getModes()) {
                    player.sendMessage(" §7- §f" + mode.id() + " §8(" + mode.display() + ")");
                }
                player.sendMessage("§eMapas BedWars: §f" + bedWarsMaps.size());
                break;
            default:
                break;
        }
        return true;
    }

    private boolean openTestDialog(CommandSender sender, String[] args) {
        if (!(sender instanceof Player)) {
            sender.sendMessage("Este teste so pode ser aberto por um jogador.");
            return true;
        }
        Player player = (Player) sender;
        if (!player.isOp()) {
            player.sendMessage("§cSomente operadores podem testar os dialogos.");
            return true;
        }
        String lobbyWorld = BedWars.config.getLobbyWorldName();
        if (lobbyWorld == null || !player.getWorld().getName().equalsIgnoreCase(lobbyWorld)) {
            player.sendMessage("§cUse este comando no lobby BedWars (" + lobbyWorld + ").");
            return true;
        }
        if (args.length != 2) {
            player.sendMessage("§eUso: /rmg test <jogar|loja|melhorias>");
            return true;
        }

        String screen = args[1].toLowerCase(Locale.ROOT);
        boolean opened;
        if (screen.equals("jogar") || screen.equals("play")) {
            opened = dialogs != null && dialogs.openTestPlay(player);
        } else if (screen.equals("loja") || screen.equals("shop")) {
            opened = dialogs != null && dialogs.openTestShop(player);
        } else if (screen.equals("melhorias") || screen.equals("upgrades")) {
            opened = dialogs != null && dialogs.openTestUpgrades(player);
        } else {
            player.sendMessage("§eUso: /rmg test <jogar|loja|melhorias>");
            return true;
        }

        if (!opened) {
            player.sendMessage("§cNao foi possivel abrir esse dialogo. Verifique se o Dialog Engine carregou os arquivos.");
        } else {
            player.sendMessage("§aDialogo aberto em modo de teste; compras e melhorias estao desativadas.");
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (command.getName().equalsIgnoreCase("entrar")) {
            if (args.length != 1) return List.of();
            List<String> options = new ArrayList<>(List.of("bed_solo", "bed_duo", "bed_trio"));
            if (ffa != null) {
                for (FfaMinigamesModule.MiniMode mode : ffa.getModes()) options.add("duelo_" + mode.id());
            }
            return filterPrefix(options, args[0]);
        }
        if (args.length == 1) {
            List<String> options = new ArrayList<>(List.of("menu", "bedwars", "sair", "join", "joinmode", "modo"));
            if (sender.isOp()) options.addAll(List.of("savekit", "setspawn", "tp", "reload", "list", "test"));
            return filterPrefix(options, args[0]);
        }
        if (args.length == 2) {
            if (args[0].equalsIgnoreCase("join")) {
                List<String> options = new ArrayList<>(List.of("bedwars"));
                if (ffa != null) ffa.getModes().forEach(mode -> options.add(mode.id()));
                return filterPrefix(options, args[1]);
            }
            if (args[0].equalsIgnoreCase("modo") || args[0].equalsIgnoreCase("joinmode")) {
                return ffa == null ? List.of()
                        : filterPrefix(ffa.getModes().stream().map(FfaMinigamesModule.MiniMode::id)
                        .collect(Collectors.toList()), args[1]);
            }
            if (args[0].equalsIgnoreCase("savekit") || args[0].equalsIgnoreCase("setspawn")) {
                return ffa == null ? List.of()
                        : filterPrefix(ffa.getModes().stream().map(FfaMinigamesModule.MiniMode::id)
                        .collect(Collectors.toList()), args[1]);
            }
            if (args[0].equalsIgnoreCase("tp")) {
                return ffa == null ? List.of()
                        : filterPrefix(ffa.getModes().stream()
                                .flatMap(mode -> ffa.getArenas(mode.id()).stream())
                                .map(FfaMinigamesModule.MiniArena::id).distinct().collect(Collectors.toList()), args[1]);
            }
            if (args[0].equalsIgnoreCase("test")) {
                return filterPrefix(List.of("jogar", "loja", "melhorias"), args[1]);
            }
        }
        if (args.length == 3 && args[0].equalsIgnoreCase("join")) {
            if (args[1].equalsIgnoreCase("bedwars")) {
                return filterPrefix(bedWarsMaps.values().stream().map(BedWarsMap::id).collect(Collectors.toList()), args[2]);
            }
            return ffa == null ? List.of()
                    : filterPrefix(ffa.getArenas(args[1]).stream().map(FfaMinigamesModule.MiniArena::id)
                    .collect(Collectors.toList()),
                    args[2]);
        }
        return List.of();
    }

    private boolean handleEntrar(CommandSender sender, String[] args) {
        if (!(sender instanceof Player)) {
            sender.sendMessage("Este comando só pode ser usado por um jogador.");
            return true;
        }
        Player player = (Player) sender;
        if (args.length == 0) {
            joinLastQueue(player);
            return true;
        }
        if (args.length != 1) {
            player.sendMessage("§eUso: /entrar [bed_solo|bed_duo|bed_trio|duelo_modo]");
            return true;
        }
        String target = args[0].toLowerCase(Locale.ROOT);
        switch (target) {
            case "bed_solo":
                joinRandomBedWarsGroup(player, "Solo");
                return true;
            case "bed_duo":
            case "bed_duplas":
                joinRandomBedWarsGroup(player, "Duplas");
                return true;
            case "bed_trio":
            case "bed_trios":
                joinRandomBedWarsGroup(player, "Trios");
                return true;
            default:
                break;
        }
        if (target.startsWith("duelo_") && duel != null) {
            joinQueueFromAnywhere(player, () -> {
                if (duel != null) duel.joinQueue(player, target.substring("duelo_".length()));
            });
            return true;
        }
        player.sendMessage("§eUso: /entrar [bed_solo|bed_duo|bed_trio|duelo_modo]");
        return true;
    }

    /**
     * {@code /entrar} sem argumentos entra na ultima fila anunciada no chat
     * (BedWars, FFA ou duelo). Sem historico, abre o menu de modos.
     */
    private void joinLastQueue(Player player) {
        QueueTracker.Snapshot last = queueTracker.snapshot();
        if (last == null) {
            player.sendMessage("§7Nenhuma fila anunciada ainda; abrindo o menu de modos.");
            openArenaMenu(player);
            return;
        }
        player.sendMessage("§7Entrando na ultima fila anunciada: §f" + last.label);
        switch (last.kind) {
            case QueueTracker.KIND_BEDWARS:
                if (last.arenaId != null) requestBedWarsArena(player, last.arenaId);
                break;
            case QueueTracker.KIND_FFA:
                if (ffa != null && last.modeId != null) {
                    joinQueueFromAnywhere(player, () -> {
                        if (ffa != null) ffa.joinMode(player, last.modeId);
                    });
                }
                break;
            case QueueTracker.KIND_DUEL:
                if (duel != null && last.modeId != null) {
                    joinQueueFromAnywhere(player, () -> {
                        if (duel != null) duel.joinQueue(player, last.modeId);
                    });
                }
                break;
            default:
                break;
        }
    }

    private void openModeChoice(Player player, String modeId) {
        if (ffa == null || ffa.getMode(modeId) == null) {
            player.sendMessage("§cModo FFA inválido.");
            return;
        }
        if (bedrockForms != null && bedrockForms.isEnabledFor(player)) {
            bedrockForms.openModeChoice(player, modeId);
            return;
        }
        FfaMinigamesModule.MiniMode mode = ffa.getMode(modeId);
        ArenaMenu menu = newMenu(MenuType.MODE_CHOICE, 27, "§6" + mode.display(), mode.id(), 0);
        menu.getInventory().setItem(11, menuItem(mode.icon(), "§aFFA - Todos contra todos",
                "§7Lutas livres contra todos os jogadores.",
                "§eClique para entrar."));
        menu.getInventory().setItem(15, menuItem(Material.DIAMOND_SWORD, "§bDuelo 1v1",
                "§7Fila de duelo: §e" + (duel == null ? 0 : duel.queuedCount(mode.id())),
                "§7Você será teleportado quando encontrar um oponente.",
                "§eClique para entrar na fila."));
        menu.getInventory().setItem(18, menuItem(Material.ARROW, "§7Voltar"));
        menu.getInventory().setItem(26, menuItem(material("OAK_DOOR", "WOOD_DOOR"), "§cSair do Minigames"));
        player.openInventory(menu.getInventory());
    }

    private void notifyBedWarsQueue(Player player, BedWarsMap map) {
        String group = displayGroup(map.group());
        queueTracker.record(QueueTracker.KIND_BEDWARS, map.group(), map.id(),
                "BedWars " + group + " — " + map.display());
        World lobby = Bukkit.getWorld(BedWars.config.getLobbyWorldName());
        if (lobby == null) return;
        String command = QueueTracker.joinCommand(
                new QueueTracker.Snapshot(QueueTracker.KIND_BEDWARS, map.group(), map.id(), null));
        net.kyori.adventure.text.Component message = net.kyori.adventure.text.Component.text(
                "§7[Minigames] §e" + player.getName()
                        + " §7entrou na fila de §cBedWars §8(§7" + group + "§8)")
                .append(net.kyori.adventure.text.Component.text(" §8[§aEntrar§8]")
                        .clickEvent(command == null ? null
                                : net.kyori.adventure.text.event.ClickEvent.runCommand(command)));
        for (Player online : lobby.getPlayers()) {
            ((net.kyori.adventure.audience.Audience) online).sendMessage(message);
        }
        for (Player online : Bukkit.getOnlinePlayers()) {
            if (lobby.equals(online.getWorld())) continue;
            if (isGlobalAudience(online)) {
                ((net.kyori.adventure.audience.Audience) online).sendMessage(message);
            }
        }
    }

    /**
     * AuraEssentials owns the {@code /entrar} label for chat login. Inside the
     * BedWars profile worlds the same label must open the minigames queues, so
     * route it here before Bukkit dispatches to the login command. Outside the
     * profile only queue-looking arguments (or a bare {@code /entrar}) are
     * intercepted so {@code /entrar <senha>} keeps working for auth.
     */
    @EventHandler(priority = EventPriority.LOW)
    public void onEntrarPreprocess(PlayerCommandPreprocessEvent event) {
        String message = event.getMessage();
        if (message == null || message.length() < 7
                || !message.regionMatches(true, 0, "/entrar", 0, 7)
                || (message.length() > 7 && message.charAt(7) != ' ')) {
            return;
        }
        Player player = event.getPlayer();
        String rest = message.substring(7).trim();
        String[] args = rest.isEmpty() ? new String[0] : rest.split("\\s+");
        boolean inProfile = profileWorldNames.contains(normalize(player.getWorld().getName()));
        if (!inProfile && args.length > 0 && !isMinigamesQueueTarget(args[0])) {
            return;
        }
        event.setCancelled(true);
        handleEntrar(player, args);
    }

    private static boolean isMinigamesQueueTarget(String target) {
        String normalized = target.toLowerCase(Locale.ROOT);
        return normalized.startsWith("duelo_")
                || normalized.equals("bed_solo") || normalized.equals("bed_duo")
                || normalized.equals("bed_duplas") || normalized.equals("bed_trio")
                || normalized.equals("bed_trios");
    }

    /**
     * Executa a entrada na fila. Jogadores fora do perfil (ex.: overworld)
     * são primeiro levados ao lobby do perfil — o WorldProfileManager do Aura
     * salva o inventário do mundo atual automaticamente — e só então entram
     * na fila, sem perder os itens do perfil anterior.
     */
    private boolean canBridgeProfileEntry() {
        return registeredWithAura && auraContext != null && !profileWorldNames.isEmpty();
    }

    public void joinQueueFromAnywhere(Player player, Runnable joinAction) {
        if (!canBridgeProfileEntry() || isInProfileWorld(player)) {
            joinAction.run();
            return;
        }
        World lobby = Bukkit.getWorld(BedWars.config.getLobbyWorldName());
        if (lobby == null) {
            player.sendMessage("§cO lobby dos Minigames não está carregado; tente novamente.");
            return;
        }
        Location destination = BedWars.config.getConfigLoc("lobbyLoc");
        if (destination == null || destination.getWorld() == null
                || !destination.getWorld().getName().equalsIgnoreCase(lobby.getName())) {
            destination = lobby.getSpawnLocation();
        }
        player.sendMessage("§7Entrando nos Minigames...");
        if (!player.teleport(destination)) {
            player.sendMessage("§cNão foi possível entrar nos Minigames.");
            return;
        }
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!player.isOnline()) return;
            if (!isInProfileWorld(player)) {
                player.sendMessage("§cNão foi possível entrar nos Minigames; tente novamente.");
                return;
            }
            joinAction.run();
        }, 20L);
    }

    /**
     * Audiência "global" dos anúncios de fila: jogadores que NÃO estão em
     * nenhum perfil de mundo do AuraEssentials (overworld, etc.).
     */
    private boolean isGlobalAudience(Player player) {
        if (player == null) return false;
        if (!auraProfileLookupResolved) resolveAuraProfileLookup();
        String worldName = player.getWorld().getName();
        if (auraWorldProfileManager != null && auraGetForWorldMethod != null) {
            try {
                return auraGetForWorldMethod.invoke(auraWorldProfileManager, worldName) == null;
            } catch (ReflectiveOperationException ignored) {
                // cai no fallback abaixo
            }
        }
        return !profileWorldNames.contains(normalize(worldName));
    }

    private Object auraWorldProfileManager;
    private Method auraGetForWorldMethod;
    private boolean auraProfileLookupResolved;

    private void resolveAuraProfileLookup() {
        if (auraProfileLookupResolved) return;
        auraProfileLookupResolved = true;
        Plugin aura = Bukkit.getPluginManager().getPlugin("AuraEssentials");
        if (aura == null) return;
        try {
            Object manager = aura.getClass().getMethod("getWorldProfileManager").invoke(aura);
            if (manager == null) return;
            auraWorldProfileManager = manager;
            auraGetForWorldMethod = manager.getClass().getMethod("getForWorld", String.class);
        } catch (ReflectiveOperationException ignored) {
            auraWorldProfileManager = null;
            auraGetForWorldMethod = null;
        }
    }

    /**
     * Mundos do perfil que NAO sao o lobby (entryWorld): partidas de
     * BedWars/minigames/duelos. Neles o chat e local a todo o mundo e o
     * chat global (/g) fica bloqueado.
     */
    public boolean isProfileInteriorWorld(Player player) {
        return isInProfileWorld(player) && !isProfileEntryWorld(player);
    }

    /** entryWorld do perfil (lobby2): zona de chat normal, igual ao survival. */
    public boolean isProfileEntryWorld(Player player) {
        if (!isInProfileWorld(player)) return false;
        String lobbyWorld = BedWars.config.getLobbyWorldName();
        return lobbyWorld != null && !lobbyWorld.isBlank()
                && player.getWorld().getName().equalsIgnoreCase(lobbyWorld);
    }

    /**
     * Contexto de partida do jogador para prefixos de tablist:
     * "ffa:<modo>", "duelo", "bedwars" ou "interior" (mundo de perfil sem
     * sessao identificada). Retorna null fora de mundos interiores.
     */
    public String tabContextFor(Player player) {
        if (player == null || !isProfileInteriorWorld(player)) return null;
        UUID id = player.getUniqueId();
        if (ffa != null) {
            String modeId = ffa.activeModeId(id);
            if (modeId != null && !modeId.isBlank()) return "ffa:" + modeId;
        }
        if (duel != null && duel.inDuel(id)) return "duelo";
        org.bukkit.World world = player.getWorld();
        for (com.andrei1058.bedwars.api.arena.IArena arena : Arena.getArenas()) {
            org.bukkit.World arenaWorld = arena.getWorld();
            if (arenaWorld != null && arenaWorld.equals(world)) return "bedwars";
        }
        return "interior";
    }

    /**
     * Bloqueia /g e /global dentro de partidas (mundos interiores do perfil).
     * O lobby2 nao e afetado: la o AuraEssentials responde aos comandos de
     * canal normalmente. LOWEST garante que isto rode antes do gate de
     * comandos do Aura (HIGHEST, que ignora eventos ja cancelados).
     */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onProfileChatChannelCommand(PlayerCommandPreprocessEvent event) {
        Player player = event.getPlayer();
        if (!isProfileInteriorWorld(player)) return;
        String message = event.getMessage();
        if (message == null || message.length() <= 1 || message.charAt(0) != '/') return;
        String label = message.substring(1).split("\\s+", 2)[0].toLowerCase(Locale.ROOT);
        int idx = label.indexOf(':');
        if (idx >= 0 && idx + 1 < label.length()) label = label.substring(idx + 1);
        if (label.equals("g") || label.equals("global")) {
            event.setCancelled(true);
            player.sendMessage("§cO chat global fica bloqueado durante a partida.");
        } else if (label.equals("l") || label.equals("local")) {
            event.setCancelled(true);
            player.sendMessage("§7O chat da partida já é local; é só escrever a mensagem.");
        }
    }

    /**
     * Jogadores Bedrock (Floodgate) chegam com UUID proprio e spawnam no mundo
     * vanilla. Sem este redirecionamento eles ficam fora do perfil e nao veem
     * nem sao vistos pelos jogadores Java.
     */
    @EventHandler
    public void onBedrockPlayerJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        if (!BedrockFormsManager.isBedrockPlayer(player)) return;
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!player.isOnline()) return;
            if (profileWorldNames.contains(normalize(player.getWorld().getName()))) return;
            World lobby = Bukkit.getWorld(BedWars.config.getLobbyWorldName());
            if (lobby == null) return;
            player.teleport(lobby.getSpawnLocation());
        }, 20L);
    }

    @EventHandler
    public void onPlayerJoinRejoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        ReJoin rejoin = ReJoin.getPlayer(player);
        if (rejoin == null) return;
        if (rejoin.canReJoin()) {
            player.sendMessage("§aVocê pode reconectar à partida de §cBedWars§a!");
            ((net.kyori.adventure.audience.Audience) player).sendMessage(
                    net.kyori.adventure.text.Component.text("§b§l[Clique aqui para reconectar]")
                            .clickEvent(net.kyori.adventure.text.event.ClickEvent.runCommand("/reconectar")));
        } else {
            player.sendMessage("§cNão foi possível reconectar: sua cama foi destruída ou a partida encerrou.");
        }
    }

    public boolean isInProfileWorld(Player player) {
        return player != null && profileWorldNames.contains(normalize(player.getWorld().getName()));
    }

    @EventHandler
    public void onPlayerQuitRestoreXp(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        float[] backup = vanillaXpBackup.remove(player.getUniqueId());
        if (backup == null) return;
        restoreVanillaXp(player, backup);
    }

    /**
     * Mortes dentro dos mundos do perfil (lobby2, arenas, FFA, duelos) não
     * devem dropar nem zerar o XP do survival/overworld. O XP exibido ali é
     * o nível BedWars ou o backup do vanilla — nenhum dos dois deve vazar
     * como perda real ao morrer.
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onProfileDeathKeepVanillaXp(org.bukkit.event.entity.PlayerDeathEvent event) {
        Player player = event.getEntity();
        if (!isInProfileWorld(player)) return;
        event.setDroppedExp(0);
        event.setKeepLevel(true);
        float[] backup = vanillaXpBackup.get(player.getUniqueId());
        if (backup != null) {
            restoreVanillaXp(player, backup);
        }
    }

    private static void restoreVanillaXp(Player player, float[] backup) {
        player.setLevel((int) backup[0]);
        player.setExp(backup[1]);
        player.setTotalExperience((int) backup[2]);
    }

    private void tickProfileXpBar() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            UUID id = player.getUniqueId();
            boolean inProfile = profileWorldNames.contains(normalize(player.getWorld().getName()));
            if (!inProfile) {
                float[] backup = vanillaXpBackup.remove(id);
                if (backup != null) {
                    restoreVanillaXp(player, backup);
                }
                continue;
            }
            if (isXpBarSuppressed(player)) {
                // Mantém o backup durante partida/FFA/duelo: se o jogador
                // morrer lá dentro o XP zera, mas o próximo tick restaura —
                // o XP do survival não se perde ao voltar ao lobby2.
                if (!vanillaXpBackup.containsKey(id)) {
                    vanillaXpBackup.put(id, new float[]{player.getLevel(), player.getExp(), player.getTotalExperience()});
                }
                float[] backup = vanillaXpBackup.get(id);
                if (backup != null) {
                    restoreVanillaXp(player, backup);
                }
                continue;
            }
            PlayerLevel level = PlayerLevel.getLevelByPlayer(id);
            if (level == null) continue;
            if (!vanillaXpBackup.containsKey(id)) {
                vanillaXpBackup.put(id, new float[]{player.getLevel(), player.getExp(), player.getTotalExperience()});
            }
            int nextCost = Math.max(1, level.getNextLevelCost());
            float progress = Math.min(0.999f, Math.max(0.0f, level.getCurrentXp() / (float) nextCost));
            player.setLevel(level.getLevel());
            player.setExp(progress);
        }
    }

    private boolean isXpBarSuppressed(Player player) {
        if (BedWars.getAPI().getArenaUtil().getArenaByPlayer(player) != null) return true;
        if (ffa != null && (ffa.isActive(player.getUniqueId()) || ffa.isInSetup(player.getUniqueId()))) return true;
        return duel != null && duel.isInDuel(player.getUniqueId());
    }

    private List<String> filterPrefix(List<String> values, String prefix) {
        String normalizedPrefix = prefix.toLowerCase(Locale.ROOT);
        return values.stream().filter(value -> value.toLowerCase(Locale.ROOT).startsWith(normalizedPrefix))
                .collect(Collectors.toList());
    }

    private void openArenaMenu(Player player) {
        if (bedrockForms != null && bedrockForms.isEnabledFor(player)) {
            bedrockForms.openMainMenu(player);
            return;
        }
        ArenaMenu menu = newMenu(MenuType.MAIN, 27, "§9Minigames", null, 0);
        menu.getInventory().setItem(11, menuItem(material("RED_BED", "BED"), "§cBedWars",
                "§7Solo, Duplas, Trios e mapas"));
        menu.getInventory().setItem(13, menuItem(Material.DIAMOND_SWORD, "§bDuelo 1v1",
                "§7Fila de duelo por modo",
                "§7Escolha o modo para entrar na fila."));
        menu.getInventory().setItem(15, menuItem(Material.IRON_SWORD, "§6FFA",
                "§7Mace PvP, NoDebuff e Axe PvP"));
        menu.getInventory().setItem(22, menuItem(material("OAK_DOOR", "WOOD_DOOR"), "§cSair do Minigames",
                "§7Retorna ao lobby e restaura seus itens."));
        player.openInventory(menu.getInventory());
    }

    private void openBedWarsMenu(Player player) {
        if (bedrockForms != null && bedrockForms.isEnabledFor(player)) {
            bedrockForms.openBedWarsMenu(player);
            return;
        }
        ArenaMenu menu = newMenu(MenuType.BEDWARS, 27, "§cBedWars", null, 0);
        menu.getInventory().setItem(10, groupItem(material("RED_BED", "BED"), "§cSolo", "Solo"));
        menu.getInventory().setItem(13, groupItem(material("RED_BED", "BED"), "§cDuplas", "Duplas"));
        menu.getInventory().setItem(16, groupItem(material("RED_BED", "BED"), "§cTrios", "Trios"));
        menu.getInventory().setItem(22, menuItem(material("OAK_SIGN", "SIGN"), "§cMapas",
                "§7Todos os mapas BedWars"));
        menu.getInventory().setItem(18, menuItem(Material.ARROW, "§7Voltar"));
        menu.getInventory().setItem(26, menuItem(material("OAK_DOOR", "WOOD_DOOR"), "§cSair do Minigames"));
        player.openInventory(menu.getInventory());
    }

    private ItemStack groupItem(Material material, String title, String group) {
        List<BedWarsMap> maps = new ArrayList<>(mapsForGroup(group));
        int queued = maps.stream().mapToInt(map -> getBedWarsQueuedCount(map.id())).sum();
        int playing = maps.stream().mapToInt(map -> getBedWarsPlayingCount(map.id())).sum();
        return menuItem(material, title, "§7Mapas: §f" + maps.size(),
                "§7Fila: §e" + queued, "§7Jogando: §a" + playing,
                "§eClique para entrar em um mapa.");
    }

    private void openFfaModes(Player player) {
        if (bedrockForms != null && bedrockForms.isEnabledFor(player)) {
            bedrockForms.openFfaModes(player);
            return;
        }
        List<FfaMinigamesModule.MiniMode> modes = ffa == null ? List.of() : ffa.getModes();
        ArenaMenu menu = newMenu(MenuType.FFA_MODES, 27, "§6FFA - Modos", null, 0);
        int[] slots = {10, 13, 16, 22, 24};
        for (int index = 0; index < Math.min(modes.size(), slots.length); index++) {
            FfaMinigamesModule.MiniMode mode = modes.get(index);
            int queued = ffa.getModeQueuedCount(mode.id());
            int playing = ffa.getModePlayingCount(mode.id());
            menu.getInventory().setItem(slots[index], menuItem(mode.icon(), "§6" + mode.display(),
                    "§7Mapas: §f" + ffa.getArenas(mode.id()).size(),
                    "§7Fila: §e" + queued, "§7Jogando: §a" + playing,
                    "§eClique para escolher um mapa."));
            menu.setMode(slots[index], mode.id());
        }
        menu.getInventory().setItem(18, menuItem(Material.ARROW, "§7Voltar"));
        menu.getInventory().setItem(26, menuItem(material("OAK_DOOR", "WOOD_DOOR"), "§cSair do Minigames"));
        player.openInventory(menu.getInventory());
    }

    private void openDuelModes(Player player) {
        if (bedrockForms != null && bedrockForms.isEnabledFor(player)) {
            bedrockForms.openDuelModes(player);
            return;
        }
        List<FfaMinigamesModule.MiniMode> modes = ffa == null ? List.of() : ffa.getModes();
        ArenaMenu menu = newMenu(MenuType.DUEL_MODES, 27, "§bDuelo 1v1 - Modos", null, 0);
        int[] slots = {10, 13, 16, 22, 24};
        for (int index = 0; index < Math.min(modes.size(), slots.length); index++) {
            FfaMinigamesModule.MiniMode mode = modes.get(index);
            menu.getInventory().setItem(slots[index], menuItem(mode.icon(), "§b" + mode.display(),
                    "§7Fila de duelo: §e" + (duel == null ? 0 : duel.queuedCount(mode.id())),
                    "§eClique para entrar na fila."));
            menu.setMode(slots[index], mode.id());
        }
        menu.getInventory().setItem(18, menuItem(Material.ARROW, "§7Voltar"));
        menu.getInventory().setItem(26, menuItem(material("OAK_DOOR", "WOOD_DOOR"), "§cSair do Minigames"));
        player.openInventory(menu.getInventory());
    }

    private void openBedWarsMaps(Player player, int page) {
        List<BedWarsMap> maps = new ArrayList<>(bedWarsMaps.values());
        maps.sort((first, second) -> {
            int groupCompare = first.group().compareToIgnoreCase(second.group());
            return groupCompare == 0 ? first.id().compareToIgnoreCase(second.id()) : groupCompare;
        });
        openMapPage(player, MenuType.BEDWARS_MAPS, null, maps, page, "BedWars - Mapas");
    }

    private void openFfaMaps(Player player, String modeId, int page) {
        List<FfaMinigamesModule.MiniArena> arenas = ffa == null ? List.of() : ffa.getArenas(modeId);
        List<BedWarsMap> maps = arenas.stream()
                .map(arena -> new BedWarsMap(arena.id(), arena.id(), modeId))
                .collect(Collectors.toList());
        String title = ffa == null || ffa.getMode(modeId) == null
                ? "FFA - Mapas" : "FFA - " + ffa.getMode(modeId).display();
        openMapPage(player, MenuType.FFA_MAPS, modeId, maps, page, title);
    }

    private void openMapPage(Player player, MenuType type, String modeId, List<BedWarsMap> maps, int page, String title) {
        if (bedrockForms != null && bedrockForms.isEnabledFor(player)) {
            bedrockForms.openMapPicker(player, type == MenuType.BEDWARS_MAPS, modeId, maps, title);
            return;
        }
        int pageSize = 7;
        int pages = Math.max(1, (maps.size() + pageSize - 1) / pageSize);
        int currentPage = Math.max(0, Math.min(page, pages - 1));
        String accent = type == MenuType.BEDWARS_MAPS ? "§c" : "§6";
        ArenaMenu menu = newMenu(type, 27, accent + title + " §8(" + (currentPage + 1) + "/" + pages + ")",
                modeId, currentPage);
        int start = currentPage * pageSize;
        int count = Math.min(pageSize, maps.size() - start);
        for (int index = 0; index < count; index++) {
            BedWarsMap map = maps.get(start + index);
            int slot = 10 + index;
            if (type == MenuType.BEDWARS_MAPS) {
                IArena arena = BedWars.getAPI().getArenaUtil().getArenaByName(map.id());
                int queued = getBedWarsModeQueuedCount(map.group());
                int playing = getBedWarsModePlayingCount(map.group());
                menu.getInventory().setItem(slot, menuItem(material("OAK_SIGN", "SIGN"), accent + map.display(),
                        "§7Modo: " + accent + displayGroup(map.group()),
                        "§7Fila: §e" + queued, "§7Jogando: §a" + playing,
                        "§7Status: §f" + (arena == null ? "Descarregado" : displayStatus(arena)),
                        "§eClique para entrar."));
            } else {
                int queued = ffa == null ? 0 : ffa.getQueuedCount(map.id());
                int playing = ffa == null ? 0 : ffa.getPlayingCount(map.id());
                menu.getInventory().setItem(slot, menuItem(material("OAK_SIGN", "SIGN"), accent + map.display(),
                        "§7Modo: " + accent + (ffa == null || ffa.getMode(modeId) == null
                                ? modeId : ffa.getMode(modeId).display()),
                        "§7Fila: §e" + queued, "§7Jogando: §a" + playing,
                        "§eClique para entrar."));
            }
            menu.addMap(slot, map.id());
        }
        menu.getInventory().setItem(18, menuItem(Material.ARROW, "§7Voltar"));
        if (currentPage > 0) menu.getInventory().setItem(19, menuItem(Material.PAPER, "§ePágina anterior"));
        if (currentPage + 1 < pages) menu.getInventory().setItem(25, menuItem(Material.PAPER, "§ePróxima página"));
        menu.getInventory().setItem(26, menuItem(material("OAK_DOOR", "WOOD_DOOR"), "§cSair do Minigames"));
        player.openInventory(menu.getInventory());
    }

    private ArenaMenu newMenu(MenuType type, int size, String title, String modeId, int page) {
        ArenaMenu holder = new ArenaMenu(type, modeId, page);
        Inventory inventory = Bukkit.createInventory(holder, size, title);
        holder.setInventory(inventory);
        return holder;
    }

    private ItemStack menuItem(Material material, String displayName, String... loreLines) {
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(displayName);
            if (loreLines.length > 0) meta.setLore(List.of(loreLines));
            item.setItemMeta(meta);
        }
        return item;
    }

    private Material material(String modernName, String legacyName) {
        Material modern = Material.matchMaterial(modernName);
        if (modern != null) return modern;
        Material legacy = Material.matchMaterial(legacyName);
        if (legacy == null) {
            throw new IllegalStateException("Materiais do menu indisponíveis: "
                    + modernName + " / " + legacyName);
        }
        return legacy;
    }

    String displayStatus(IArena arena) {
        switch (arena.getStatus()) {
            case waiting: return "Aguardando";
            case starting: return "Iniciando";
            case playing: return "Jogando";
            case restarting: return "Reiniciando";
            default: return "Indisponível";
        }
    }

    List<BedWarsMap> mapsForGroup(String group) {
        return bedWarsMaps.values().stream().filter(map -> matchesGroup(map.group(), group))
                .collect(Collectors.toList());
    }

    private boolean matchesGroup(String actual, String requested) {
        String normalized = normalize(actual);
        String selection = normalize(requested);
        if ("solo".equals(selection)) return "solo".equals(normalized);
        if ("duplas".equals(selection)) {
            return "doubles".equals(normalized) || "duplas".equals(normalized)
                    || "double".equals(normalized) || "doubles teams".equals(normalized);
        }
        if ("trios".equals(selection)) return "trios".equals(normalized) || "trio".equals(normalized);
        return normalized.equals(selection);
    }

    String displayGroup(String group) {
        if (matchesGroup(group, "duplas")) return "Duplas";
        if (matchesGroup(group, "trios")) return "Trios";
        return group;
    }

    private String bedWarsModeKey(String group) {
        if (matchesGroup(group, "solo")) return "solo";
        if (matchesGroup(group, "duplas")) return "duplas";
        if (matchesGroup(group, "trios")) return "trios";
        return normalize(group);
    }

    private boolean isSameBedWarsMode(String first, String second) {
        return bedWarsModeKey(first).equals(bedWarsModeKey(second));
    }

    private List<BedWarsMap> bedWarsMapsForMode(String group) {
        return bedWarsMaps.values().stream()
                .filter(map -> isSameBedWarsMode(map.group(), group))
                .collect(Collectors.toList());
    }

    int getBedWarsQueuedCount(String arenaName) {
        int pending = pendingBedWars.getOrDefault(normalize(arenaName), Collections.emptySet()).size();
        IArena arena = BedWars.getAPI().getArenaUtil().getArenaByName(arenaName);
        if (arena == null || arena.getStatus() == GameState.playing) return pending;
        return pending + arena.getPlayers().size();
    }

    int getBedWarsModeQueuedCount(String group) {
        return bedWarsMapsForMode(group).stream()
                .mapToInt(map -> getBedWarsQueuedCount(map.id()))
                .sum();
    }

    int getBedWarsPlayingCount(String arenaName) {
        IArena arena = BedWars.getAPI().getArenaUtil().getArenaByName(arenaName);
        return arena != null && arena.getStatus() == GameState.playing ? arena.getPlayers().size() : 0;
    }

    int getBedWarsModePlayingCount(String group) {
        return bedWarsMapsForMode(group).stream()
                .mapToInt(map -> getBedWarsPlayingCount(map.id()))
                .sum();
    }

    private IArena findPlayingBedWarsArena(String group) {
        IArena selected = null;
        for (BedWarsMap map : bedWarsMapsForMode(group)) {
            IArena arena = BedWars.getAPI().getArenaUtil().getArenaByName(map.id());
            if (arena != null && arena.getStatus() == GameState.playing
                    && (selected == null || arena.getPlayers().size() > selected.getPlayers().size())) {
                selected = arena;
            }
        }
        return selected;
    }

    private BedWarsMap findQueuedBedWarsMap(String group) {
        BedWarsMap selected = null;
        int selectedCount = -1;
        for (BedWarsMap map : bedWarsMapsForMode(group)) {
            IArena arena = BedWars.getAPI().getArenaUtil().getArenaByName(map.id());
            int pending = pendingBedWars.getOrDefault(normalize(map.id()), Collections.emptySet()).size();
            boolean hasQueue = pending > 0 || (arena != null
                    && (arena.getStatus() == GameState.waiting || arena.getStatus() == GameState.starting)
                    && !arena.getPlayers().isEmpty());
            if (!hasQueue) continue;
            int queued = getBedWarsQueuedCount(map.id());
            if (selected == null || queued > selectedCount) {
                selected = map;
                selectedCount = queued;
            }
        }
        return selected;
    }

    boolean requestBedWarsArena(Player player, String arenaName) {
        if (canBridgeProfileEntry() && !isInProfileWorld(player)) {
            joinQueueFromAnywhere(player, () -> requestBedWarsArena(player, arenaName));
            return true;
        }
        BedWarsMap requestedMap = bedWarsMaps.get(normalize(arenaName));
        if (requestedMap == null) {
            player.sendMessage("§cMapa BedWars não encontrado: " + arenaName);
            return false;
        }
        if (duel != null) duel.leaveForBedWars(player);
        if (ffa != null && !ffa.leaveForBedWars(player)) return false;
        IArena currentArena = BedWars.getAPI().getArenaUtil().getArenaByPlayer(player);
        if (currentArena != null) {
            if (currentArena.isSpectator(player)) return true;
            player.sendMessage("§cSaia da partida atual antes de entrar em outro modo BedWars.");
            return false;
        }
        IArena playingArena = findPlayingBedWarsArena(requestedMap.group());
        if (playingArena != null) {
            cancelArenaUnload(playingArena.getArenaName());
            if (playingArena.addSpectator(player, false, null)) return true;
            player.sendMessage("§cNão foi possível assistir à partida ativa deste modo.");
            return false;
        }
        BedWarsMap queuedMap = findQueuedBedWarsMap(requestedMap.group());
        return requestBedWarsMap(player, queuedMap == null ? requestedMap : queuedMap);
    }

    private boolean requestBedWarsMap(Player player, BedWarsMap map) {
        IArena arena = BedWars.getAPI().getArenaUtil().getArenaByName(map.id());
        if (arena != null) {
            cancelArenaUnload(arena.getArenaName());
            if (!arena.addPlayer(player, false)) {
                player.sendMessage("§cNão foi possível entrar em " + arena.getDisplayName() + ".");
                return false;
            }
            notifyBedWarsQueue(player, map);
            return true;
        }
        String key = normalize(map.id());
        Set<UUID> waiting = pendingBedWars.computeIfAbsent(key, ignored -> new LinkedHashSet<>());
        if (!waiting.add(player.getUniqueId())) {
            player.sendMessage("§eSeu mapa está carregando; aguarde.");
            return true;
        }
        notifyBedWarsQueue(player, map);
        player.closeInventory();
        player.sendMessage("§eCarregando mapa " + map.display() + "...");
        if (waiting.size() == 1) {
            try {
                BedWars.getAPI().getArenaUtil().loadArena(map.id(), player);
                schedulePendingJoinTimeout(map.id());
            } catch (RuntimeException exception) {
                pendingBedWars.remove(key);
                player.sendMessage("§cFalha ao carregar o mapa BedWars.");
                plugin.getLogger().log(java.util.logging.Level.SEVERE,
                        "Falha ao solicitar carregamento da arena " + map.id(), exception);
                return false;
            }
        }
        return true;
    }

    private void schedulePendingJoinTimeout(String arenaName) {
        String key = normalize(arenaName);
        BukkitTask previous = pendingJoinTimeouts.remove(key);
        if (previous != null) previous.cancel();
        long timeout = Math.max(200L,
                BedWars.config.getYml().getLong("minigames.dynamic-worlds.load-timeout-seconds", 60L) * 20L);
        BukkitTask task = Bukkit.getScheduler().runTaskLater(plugin, () -> {
            pendingJoinTimeouts.remove(key);
            Set<UUID> waiting = pendingBedWars.remove(key);
            if (waiting == null || BedWars.getAPI().getArenaUtil().getArenaByName(arenaName) != null) return;
            for (UUID playerId : waiting) {
                Player player = Bukkit.getPlayer(playerId);
                if (player != null) player.sendMessage("§cO carregamento do mapa expirou. Tente novamente.");
            }
        }, timeout);
        pendingJoinTimeouts.put(key, task);
    }

    private void loadBedWarsMaps() {
        bedWarsMaps.clear();
        File directory = new File(BedWars.getBedWarsDataFolder(), "Arenas");
        File[] files = directory.listFiles((dir, name) -> name.toLowerCase(Locale.ROOT).endsWith(".yml"));
        if (files == null) return;
        java.util.Arrays.sort(files, (first, second) -> first.getName().compareToIgnoreCase(second.getName()));
        for (File file : files) {
            String id = file.getName().substring(0, file.getName().length() - 4);
            YamlConfiguration config = YamlConfiguration.loadConfiguration(file);
            String group = config.getString("group", "Default");
            String display = config.getString("display-name", id);
            bedWarsMaps.put(normalize(id), new BedWarsMap(id, display, group));
        }
    }

    private Set<String> configuredBedWarsArenaNames() {
        Set<String> names = new LinkedHashSet<>();
        File directory = new File(BedWars.getBedWarsDataFolder(), "Arenas");
        File[] files = directory.listFiles((dir, name) -> name.toLowerCase(Locale.ROOT).endsWith(".yml"));
        if (files == null) return names;
        for (File file : files) names.add(file.getName().substring(0, file.getName().length() - 4));
        return names;
    }

    private void scheduleStartupWorldUnloads() {
        if (!BedWars.isLazyArenaWorldLoadingEnabled()) return;
        for (BedWarsMap map : bedWarsMaps.values()) {
            IArena arena = BedWars.getAPI().getArenaUtil().getArenaByName(map.id());
            if (arena != null) {
                scheduleArenaUnload(arena);
                continue;
            }
            World world = Bukkit.getWorld(map.id());
            if (world != null) scheduleOrphanWorldUnload(map.id());
        }
    }

    private void scheduleArenaUnload(IArena arena) {
        if (!BedWars.isLazyArenaWorldLoadingEnabled() || arena == null) return;
        cancelArenaUnload(arena.getArenaName());
        int seconds = Math.max(1,
                BedWars.config.getYml().getInt("minigames.dynamic-worlds.unload-after-seconds", 20));
        String key = normalize(arena.getArenaName());
        BukkitTask task = Bukkit.getScheduler().runTaskLater(plugin, () -> {
            idleArenaUnloads.remove(key);
            IArena current = BedWars.getAPI().getArenaUtil().getArenaByName(arena.getArenaName());
            if (current != arena || current.getStatus() != GameState.waiting
                    || !current.getPlayers().isEmpty() || !current.getSpectators().isEmpty()
                    || current.getWorld() == null || !current.getWorld().getPlayers().isEmpty()
                    || !pendingBedWars.getOrDefault(key, Collections.emptySet()).isEmpty()) return;
            plugin.getLogger().info("Descarregando arena BedWars ociosa: " + current.getArenaName());
            current.disable();
        }, seconds * 20L);
        idleArenaUnloads.put(key, task);
    }

    private void scheduleOrphanWorldUnload(String worldName) {
        String key = "world:" + normalize(worldName);
        BukkitTask previous = idleArenaUnloads.remove(key);
        if (previous != null) previous.cancel();
        int seconds = Math.max(1,
                BedWars.config.getYml().getInt("minigames.dynamic-worlds.unload-after-seconds", 20));
        BukkitTask task = Bukkit.getScheduler().runTaskLater(plugin, () -> {
            idleArenaUnloads.remove(key);
            World world = Bukkit.getWorld(worldName);
            if (world == null || !world.getPlayers().isEmpty()) {
                if (world != null) scheduleOrphanWorldUnload(worldName);
                return;
            }
            plugin.getLogger().info("Descarregando mundo BedWars ocioso: " + worldName);
            Bukkit.unloadWorld(world, false);
        }, seconds * 20L);
        idleArenaUnloads.put(key, task);
    }

    private void cancelArenaUnload(String arenaName) {
        if (arenaName == null) return;
        String key = normalize(arenaName);
        BukkitTask task = idleArenaUnloads.remove(key);
        if (task != null) task.cancel();
        BukkitTask orphanTask = idleArenaUnloads.remove("world:" + key);
        if (orphanTask != null) orphanTask.cancel();
    }

    @EventHandler
    public void onArenaEnable(ArenaEnableEvent event) {
        refreshBedWarsProfile(null);
        String arenaName = event.getArena().getArenaName();
        String key = normalize(arenaName);
        Set<UUID> waiting = pendingBedWars.remove(key);
        BukkitTask timeout = pendingJoinTimeouts.remove(key);
        if (timeout != null) timeout.cancel();
        cancelArenaUnload(arenaName);
        Bukkit.getScheduler().runTask(plugin, () -> {
            IArena arena = BedWars.getAPI().getArenaUtil().getArenaByName(arenaName);
            if (arena == null) return;
            BedWarsMap map = bedWarsMaps.get(key);
            if (waiting != null) {
                for (UUID playerId : waiting) {
                    Player player = Bukkit.getPlayer(playerId);
                    if (player == null || !player.isOnline()) continue;
                    IArena playingArena = map == null ? null : findPlayingBedWarsArena(map.group());
                    if (playingArena != null) {
                        if (!playingArena.addSpectator(player, false, null)) {
                            player.sendMessage("§cNão foi possível assistir à partida ativa deste modo.");
                        }
                    } else if (!arena.addPlayer(player, false)) {
                        player.sendMessage("§cNão foi possível entrar em " + arena.getDisplayName() + ".");
                    }
                }
            }
            if (arena.getPlayers().isEmpty() && arena.getSpectators().isEmpty()
                    && arena.getStatus() == GameState.waiting) {
                scheduleArenaUnload(arena);
            }
        });
    }

    @EventHandler
    public void onArenaDisable(ArenaDisableEvent event) {
        cancelArenaUnload(event.getArenaName());
        refreshBedWarsProfile(event.getWorldName());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onArenaPlayerJoin(PlayerJoinArenaEvent event) {
        if (event.isCancelled()) return;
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
    public void onArenaMenuClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player)) {
            return;
        }
        Inventory top = event.getView().getTopInventory();
        if (!(top.getHolder() instanceof ArenaMenu)) {
            return;
        }
        event.setCancelled(true);
        int slot = event.getRawSlot();
        if (slot < 0 || slot >= top.getSize()) {
            return;
        }
        ArenaMenu menu = (ArenaMenu) top.getHolder();
        Player player = (Player) event.getWhoClicked();
        String mapName = menu.mapAt(slot);
        if (mapName != null) {
            player.closeInventory();
            if (menu.type() == MenuType.BEDWARS_MAPS) requestBedWarsArena(player, mapName);
            else if (ffa != null) joinQueueFromAnywhere(player, () -> {
                if (ffa != null) ffa.join(player, menu.modeId(), mapName);
            });
            return;
        }
        if (slot == 26) {
            player.closeInventory();
            if (ffa == null || !ffa.leaveAny(player, true)) {
                player.sendMessage("§cVocê não está em uma partida de Minigames.");
            }
            return;
        }
        switch (menu.type()) {
            case MAIN:
                if (slot == 11) openBedWarsMenu(player);
                else if (slot == 13) openDuelModes(player);
                else if (slot == 15) openFfaModes(player);
                else if (slot == 22) {
                    player.closeInventory();
                    if (ffa == null || !ffa.leaveAny(player, true)) {
                        player.sendMessage("§cVocê não está em uma partida de Minigames.");
                    }
                }
                break;
            case BEDWARS:
                if (slot == 10) joinRandomBedWarsGroup(player, "Solo");
                else if (slot == 13) joinRandomBedWarsGroup(player, "Duplas");
                else if (slot == 16) joinRandomBedWarsGroup(player, "Trios");
                else if (slot == 22) openBedWarsMaps(player, 0);
                else if (slot == 18) openArenaMenu(player);
                break;
            case FFA_MODES: {
                FfaMinigamesModule.MiniMode mode = menu.modeAt(slot) == null || ffa == null
                        ? null : ffa.getMode(menu.modeAt(slot));
                if (mode != null) openModeChoice(player, mode.id());
                else if (slot == 18) openArenaMenu(player);
                break;
            }
            case BEDWARS_MAPS:
                if (slot == 18) openBedWarsMenu(player);
                else if (slot == 19) openBedWarsMaps(player, menu.page() - 1);
                else if (slot == 25) openBedWarsMaps(player, menu.page() + 1);
                break;
            case DUEL_MODES: {
                FfaMinigamesModule.MiniMode mode = menu.modeAt(slot) == null || ffa == null
                        ? null : ffa.getMode(menu.modeAt(slot));
                if (mode != null) {
                    player.closeInventory();
                    joinQueueFromAnywhere(player, () -> {
                        if (duel != null) duel.joinQueue(player, mode.id());
                    });
                } else if (slot == 18) openArenaMenu(player);
                break;
            }
            case MODE_CHOICE:
                if (slot == 11) {
                    player.closeInventory();
                    joinQueueFromAnywhere(player, () -> {
                        if (ffa != null) ffa.joinMode(player, menu.modeId());
                    });
                }
                else if (slot == 15) {
                    player.closeInventory();
                    joinQueueFromAnywhere(player, () -> {
                        if (duel != null) duel.joinQueue(player, menu.modeId());
                    });
                }
                else if (slot == 18) openFfaModes(player);
                break;
            case FFA_MAPS:
                if (slot == 18) openModeChoice(player, menu.modeId());
                else if (slot == 19) openFfaMaps(player, menu.modeId(), menu.page() - 1);
                else if (slot == 25) openFfaMaps(player, menu.modeId(), menu.page() + 1);
                break;
        }
    }

    void joinRandomBedWarsGroup(Player player, String group) {
        List<BedWarsMap> maps = new ArrayList<>(mapsForGroup(group));
        if (maps.isEmpty()) {
            player.sendMessage("§cNão há mapas configurados para " + group + ".");
            return;
        }
        maps.sort((first, second) -> first.id().compareToIgnoreCase(second.id()));
        requestBedWarsArena(player, maps.get(0).id());
    }

    @EventHandler
    public void onArenaMenuDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof ArenaMenu) {
            event.setCancelled(true);
        }
    }

    private static String normalize(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    }

    private enum MenuType {
        MAIN, BEDWARS, FFA_MODES, DUEL_MODES, MODE_CHOICE, BEDWARS_MAPS, FFA_MAPS
    }

    static final class BedWarsMap {
        private final String id;
        private final String display;
        private final String group;

        private BedWarsMap(String id, String display, String group) {
            this.id = id;
            this.display = display;
            this.group = group;
        }

        String id() { return id; }
        String display() { return display; }
        String group() { return group; }
    }

    private static final class ArenaMenu implements InventoryHolder {
        private final MenuType type;
        private final String modeId;
        private final int page;
        private final Map<Integer, String> maps = new LinkedHashMap<>();
        private final Map<Integer, String> modes = new LinkedHashMap<>();
        private Inventory inventory;

        private ArenaMenu(MenuType type, String modeId, int page) {
            this.type = type;
            this.modeId = modeId;
            this.page = page;
        }

        private void setInventory(Inventory inventory) {
            this.inventory = inventory;
        }

        private void addMap(int slot, String mapName) {
            maps.put(slot, mapName);
        }

        private String mapAt(int slot) {
            return maps.get(slot);
        }

        private void setMode(int slot, String modeId) {
            modes.put(slot, modeId);
        }

        private String modeAt(int slot) {
            return modes.get(slot);
        }

        private MenuType type() {
            return type;
        }

        private String modeId() {
            return modeId;
        }

        private int page() {
            return page;
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }
}
