package com.andrei1058.bedwars.rocha;

import com.andrei1058.bedwars.BedWars;
import com.andrei1058.bedwars.levels.LevelGlyphs;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Visual de nivel nos mundos interiores do perfil (minigames/duelos/arenas):
 * nametag acima da cabeca e tablist mostram o glyph de nivel a esquerda e o
 * nick na cor do tier. O lobby2 (entryWorld) nao e afetado — la vale o
 * visual normal do AuraEssentials.
 *
 * Como cada jogador FFA pode ter scoreboard propria, as teams sao aplicadas
 * em TODA scoreboard de jogador interior, cobrindo todos os jogadores
 * interiores visiveis naquele mundo.
 */
final class MinigameVisuals implements org.bukkit.event.Listener, AutoCloseable {
    private static final int TIER_COUNT = 6;
    private static final String TEAM_PREFIX = "mg_";
    private static final List<String> DEFAULT_COLORS = List.of("&a", "&b", "&3", "&6", "&d", "&c");

    private final JavaPlugin plugin;
    private final Map<UUID, String> appliedTab = new HashMap<>();
    private List<String> tierColors = DEFAULT_COLORS;
    private boolean configEnabled = true;
    private boolean tabEnabled = true;
    private final Map<String, String> tabContexts = new HashMap<>();
    private final Map<String, String> tabModes = new HashMap<>();
    private boolean enabled;
    private BukkitTask task;

    MinigameVisuals(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    void enable() {
        loadConfig();
        Bukkit.getPluginManager().registerEvents(this, plugin);
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::refreshSafe, 40L, 40L);
        enabled = true;
    }

    @Override
    public void close() {
        enabled = false;
        if (task != null) {
            task.cancel();
            task = null;
        }
        appliedTab.clear();
    }

    private void loadConfig() {
        File file = new File(BedWars.getBedWarsDataFolder(), "RochaMinigames/config.yml");
        YamlConfiguration yml = YamlConfiguration.loadConfiguration(file);
        if (!yml.getBoolean("nametag.enabled", true)) {
            configEnabled = false;
            return;
        }
        List<String> colors = yml.getStringList("nametag.colors");
        if (colors.size() == TIER_COUNT) {
            tierColors = new ArrayList<>(colors);
        }
        tabEnabled = yml.getBoolean("tablist.enabled", true);
        tabContexts.clear();
        tabModes.clear();
        loadPrefixSection(yml, "tablist.contexts", tabContexts);
        loadPrefixSection(yml, "tablist.modes", tabModes);
        if (tabContexts.isEmpty()) {
            tabContexts.put("bedwars", "&c[BedWars]");
            tabContexts.put("duelo", "&6[Duelo]");
            tabContexts.put("ffa", "&e[FFA]");
            tabContexts.put("interior", "&7[Minigames]");
        }
    }

    private static void loadPrefixSection(YamlConfiguration yml, String path, Map<String, String> out) {
        org.bukkit.configuration.ConfigurationSection section = yml.getConfigurationSection(path);
        if (section == null) return;
        for (String key : section.getKeys(false)) {
            String value = section.getString(key);
            if (value != null && !value.isBlank()) out.put(key.toLowerCase(java.util.Locale.ROOT), value.trim());
        }
    }

    private void refreshSafe() {
        try {
            refresh();
        } catch (Throwable t) {
            plugin.getLogger().warning("Falha ao atualizar visual de nivel dos minigames: " + t);
        }
    }

    @org.bukkit.event.EventHandler
    public void onWorldChange(org.bukkit.event.player.PlayerChangedWorldEvent event) {
        Bukkit.getScheduler().runTask(plugin, this::refreshSafe);
    }

    @org.bukkit.event.EventHandler
    public void onRespawn(org.bukkit.event.player.PlayerRespawnEvent event) {
        Bukkit.getScheduler().runTaskLater(plugin, this::refreshSafe, 2L);
    }

    @org.bukkit.event.EventHandler
    public void onQuit(org.bukkit.event.player.PlayerQuitEvent event) {
        appliedTab.remove(event.getPlayer().getUniqueId());
        Bukkit.getScheduler().runTask(plugin, this::refreshSafe);
    }

    private void refresh() {
        if (!enabled || !configEnabled) return;
        RochaMinigamesModule rocha = BedWars.plugin == null ? null : BedWars.plugin.getRochaMinigamesModule();
        if (rocha == null) return;

        List<Player> interior = new ArrayList<>();
        Set<UUID> interiorIds = new HashSet<>();
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (rocha.isProfileInteriorWorld(player)) {
                interior.add(player);
                interiorIds.add(player.getUniqueId());
            }
        }

        // Quem saiu do interior volta ao nome padrao; o Aura reaplica o
        // visual correto (rank do lobby2/survival) na sequencia.
        Iterator<Map.Entry<UUID, String>> it = appliedTab.entrySet().iterator();
        while (it.hasNext()) {
            UUID id = it.next().getKey();
            Player player = Bukkit.getPlayer(id);
            if (player == null || interiorIds.contains(id)) continue;
            try {
                player.setPlayerListName(player.getName());
            } catch (Throwable ignored) {
            }
            it.remove();
        }

        if (interior.isEmpty()) return;

        for (Player viewer : interior) {
            Scoreboard board = viewer.getScoreboard();
            if (board == null && Bukkit.getScoreboardManager() != null) {
                board = Bukkit.getScoreboardManager().getMainScoreboard();
            }
            if (board == null) continue;
            ensureTeams(board);
            for (Player target : interior) {
                syncEntry(board, target);
            }
            cleanupStaleEntries(board, interiorIds);
        }

        for (Player target : interior) {
            syncTab(target);
        }
    }

    private void ensureTeams(Scoreboard board) {
        for (int tier = 0; tier < TIER_COUNT; tier++) {
            String name = TEAM_PREFIX + tier;
            Team team = board.getTeam(name);
            if (team == null) {
                team = board.registerNewTeam(name);
            }
            String color = tierColors.get(tier);
            String prefix = colorize(color) + LevelGlyphs.forTier(tier) + " ";
            if (!prefix.equals(team.getPrefix())) {
                team.setPrefix(prefix);
            }
            setTeamColor(team, chatColor(color));
        }
    }

    // Team.setColor nao existe na API 1.8.8 usada na compilacao, mas existe
    // no servidor moderno em runtime — resolvido via reflection.
    private static void setTeamColor(Team team, ChatColor color) {
        try {
            java.lang.reflect.Method m = team.getClass().getMethod("setColor", ChatColor.class);
            m.invoke(team, color);
        } catch (Throwable ignored) {
        }
    }

    private void syncEntry(Scoreboard board, Player target) {
        String entry = target.getName();
        String desired = TEAM_PREFIX + LevelGlyphs.tierForPlayer(target);
        Team current = board.getEntryTeam(entry);
        if (current != null && current.getName().equals(desired)) return;
        if (current != null) {
            current.removeEntry(entry);
        }
        Team team = board.getTeam(desired);
        if (team != null) {
            team.addEntry(entry);
        }
    }

    /** Remove entradas de jogadores que nao estao mais no interior. */
    private void cleanupStaleEntries(Scoreboard board, Set<UUID> interiorIds) {
        for (int tier = 0; tier < TIER_COUNT; tier++) {
            Team team = board.getTeam(TEAM_PREFIX + tier);
            if (team == null) continue;
            for (String entry : new ArrayList<>(team.getEntries())) {
                Player owner = Bukkit.getPlayerExact(entry);
                if (owner == null || !interiorIds.contains(owner.getUniqueId())) {
                    team.removeEntry(entry);
                }
            }
        }
    }

    private void syncTab(Player target) {
        String raw;
        if (tabEnabled) {
            String prefix = tabPrefixFor(target);
            raw = prefix == null ? target.getName() : prefix + " &f" + target.getName();
        } else {
            int tier = LevelGlyphs.tierForPlayer(target);
            raw = tierColors.get(tier) + LevelGlyphs.forTier(tier) + " " + target.getName();
        }
        if (raw.equals(appliedTab.get(target.getUniqueId()))) return;
        try {
            target.setPlayerListName(colorize(raw));
            appliedTab.put(target.getUniqueId(), raw);
        } catch (Throwable ignored) {
        }
    }

    /** Prefixo de contexto para o tablist; null = nick puro. */
    private String tabPrefixFor(Player target) {
        RochaMinigamesModule rocha = BedWars.plugin == null ? null : BedWars.plugin.getRochaMinigamesModule();
        if (rocha == null) return null;
        String context = rocha.tabContextFor(target);
        if (context == null) return null;
        if (context.startsWith("ffa:")) {
            String modeId = context.substring(4);
            String modePrefix = tabModes.get(modeId.toLowerCase(java.util.Locale.ROOT));
            if (modePrefix != null) return modePrefix;
            return tabContexts.getOrDefault("ffa", tabContexts.get("interior"));
        }
        return tabContexts.get(context);
    }

    private static String colorize(String raw) {
        return ChatColor.translateAlternateColorCodes('&', raw);
    }

    private static ChatColor chatColor(String legacyColor) {
        if (legacyColor == null || legacyColor.isEmpty()) return ChatColor.WHITE;
        ChatColor chat = ChatColor.getByChar(legacyColor.charAt(legacyColor.length() - 1));
        return chat == null ? ChatColor.WHITE : chat;
    }
}
