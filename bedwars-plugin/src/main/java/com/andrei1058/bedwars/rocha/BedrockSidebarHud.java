package com.andrei1058.bedwars.rocha;

import com.andrei1058.bedwars.BedWars;
import com.andrei1058.bedwars.api.arena.GameState;
import com.andrei1058.bedwars.api.arena.IArena;
import com.andrei1058.bedwars.api.arena.NextEvent;
import com.andrei1058.bedwars.api.arena.team.ITeam;
import com.andrei1058.bedwars.api.arena.team.TeamColor;
import com.andrei1058.bedwars.arena.Arena;
import com.andrei1058.bedwars.levels.internal.PlayerLevel;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scoreboard.DisplaySlot;
import org.bukkit.scoreboard.Objective;
import org.bukkit.scoreboard.Scoreboard;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Sidebar compacta para jogadores Bedrock (Geyser) dentro do contexto BedWars:
 * arenas e mundos do perfil RochaMinigames. Fora desse contexto o AuraEssentials
 * continua dono do HUD Bedrock.
 */
public final class BedrockSidebarHud {
    private static final String OBJECTIVE_NAME = "rbwui";
    private static final String OBJECTIVE_DISPLAY = "rocha.bedwars/ui";
    private static final String SWORD = "\uE284";
    private static final String TIMER = "\uE282";
    private static final String LEVEL = "\uE28C";

    private final JavaPlugin plugin;
    private final RochaMinigamesModule module;
    private Object floodgateApi;
    private Method floodgateIsFloodgatePlayer;
    private int taskId = -1;

    public BedrockSidebarHud(JavaPlugin plugin, RochaMinigamesModule module) {
        this.plugin = plugin;
        this.module = module;
        hookFloodgate();
    }

    public void enable() {
        if (taskId != -1) {
            return;
        }
        taskId = Bukkit.getScheduler().scheduleSyncRepeatingTask(plugin, () -> {
            for (Player player : Bukkit.getOnlinePlayers()) {
                if (isBedrock(player) && inBedWarsContext(player)) {
                    update(player);
                }
            }
        }, 20L, 10L);
    }

    public void disable() {
        if (taskId != -1) {
            Bukkit.getScheduler().cancelTask(taskId);
            taskId = -1;
        }
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (isBedrock(player)) {
                player.setScoreboard(Bukkit.getScoreboardManager().getMainScoreboard());
            }
        }
    }

    public boolean isBedrock(Player player) {
        if (player == null) {
            return false;
        }
        if (player.getName().startsWith(".")) {
            return true;
        }
        if (floodgateApi != null && floodgateIsFloodgatePlayer != null) {
            try {
                Object result = floodgateIsFloodgatePlayer.invoke(floodgateApi, player.getUniqueId());
                return result instanceof Boolean && (Boolean) result;
            } catch (ReflectiveOperationException ignored) {
            }
        }
        return false;
    }

    private boolean inBedWarsContext(Player player) {
        if (BedWars.getAPI().getArenaUtil().getArenaByPlayer(player) != null) {
            return true;
        }
        return module != null && module.isInProfileWorld(player);
    }

    private void update(Player player) {
        IArena arena = BedWars.getAPI().getArenaUtil().getArenaByPlayer(player);
        List<String> chips = arena == null ? lobbyChips(player) : arenaChips(player, arena);
        Scoreboard board = Bukkit.getScoreboardManager().getNewScoreboard();
        Objective objective = board.registerNewObjective(OBJECTIVE_NAME, "dummy");
        objective.setDisplayName(OBJECTIVE_DISPLAY);
        objective.setDisplaySlot(DisplaySlot.SIDEBAR);
        int score = 100;
        for (String chip : chips) {
            objective.getScore(makeUnique(chip, score)).setScore(score--);
        }
        player.setScoreboard(board);
    }

    private List<String> lobbyChips(Player player) {
        PlayerLevel level = PlayerLevel.getLevelByPlayer(player.getUniqueId());
        List<String> chips = new ArrayList<>();
        chips.add("§f" + LEVEL + " §fNivel §a" + (level == null ? 1 : level.getPlayerLevel()));
        return chips;
    }

    private List<String> arenaChips(Player player, IArena arena) {
        List<String> chips = new ArrayList<>();
        if (arena.getStatus() == GameState.waiting) {
            chips.add("§f" + arena.getPlayers().size() + "/" + arena.getMaxPlayers());
            chips.add("§eAguardando jogadores");
            return chips;
        }
        ITeam team = arena.getTeam(player);
        chips.add("§e" + SWORD + " §f" + safeKills(arena, player));
        chips.add(formatTeamStatusRow(arena));
        chips.add("§e" + TIMER + " §f" + timer(arena));
        chips.add(formatTeamChip(player, arena, team));
        return chips;
    }

    private String formatTeamChip(Player player, IArena arena, ITeam team) {
        if (team == null) {
            return arena.isSpectator(player) ? "§7■" : "§e■";
        }
        return team.getColor().chat() + "■";
    }

    private String formatTeamStatusRow(IArena arena) {
        StringBuilder out = new StringBuilder();
        for (ITeam team : arena.getTeams()) {
            if (out.length() > 0) {
                out.append(" ");
            }
            out.append("§f").append(teamBedGlyph(team.getColor(), team.isBedDestroyed()));
        }
        return out.toString();
    }

    private String teamBedGlyph(TeamColor color, boolean broken) {
        switch (color) {
            case AQUA: return broken ? "\uE2D1" : "\uE2D0";
            case BLUE: return broken ? "\uE2D3" : "\uE2D2";
            case WHITE:
            case GRAY:
            case DARK_GRAY: return broken ? "\uE2D5" : "\uE2D4";
            case GREEN:
            case DARK_GREEN: return broken ? "\uE2D7" : "\uE2D6";
            case PINK: return broken ? "\uE2D9" : "\uE2D8";
            case RED: return broken ? "\uE2DD" : "\uE2DC";
            case YELLOW: return broken ? "\uE2DF" : "\uE2DE";
            default: return "■";
        }
    }

    private String timer(IArena arena) {
        GameState state = arena.getStatus();
        if (state == GameState.starting && arena.getStartingTask() != null) {
            return String.valueOf(arena.getStartingTask().getCountdown() + 1);
        }
        if ((state == GameState.playing || state == GameState.restarting) && arena.getPlayingTask() != null) {
            int seconds = 0;
            NextEvent event = arena.getNextEvent();
            if (event == NextEvent.BEDS_DESTROY) {
                seconds = arena.getPlayingTask().getBedsDestroyCountdown();
            } else if (event == NextEvent.ENDER_DRAGON) {
                seconds = arena.getPlayingTask().getDragonSpawnCountdown();
            } else if (event == NextEvent.GAME_END) {
                seconds = arena.getPlayingTask().getGameEndCountdown();
            } else if (arena instanceof Arena) {
                Arena realArena = (Arena) arena;
                seconds = event.name().startsWith("EMERALD") ? realArena.upgradeEmeraldsCount : realArena.upgradeDiamondsCount;
            }
            return seconds <= 0 ? "0:00" : String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60);
        }
        return arena.getPlayers().size() + "/" + arena.getMaxPlayers();
    }

    private int safeKills(IArena arena, Player player) {
        try {
            return arena.getPlayerKills(player, false);
        } catch (Throwable ignored) {
            return 0;
        }
    }

    private String makeUnique(String text, int score) {
        return text + ChatColor.values()[score % ChatColor.values().length];
    }

    private void hookFloodgate() {
        try {
            Class<?> apiClass = Class.forName("org.geysermc.floodgate.api.FloodgateApi");
            Method getInstance = apiClass.getMethod("getInstance");
            floodgateApi = getInstance.invoke(null);
            floodgateIsFloodgatePlayer = apiClass.getMethod("isFloodgatePlayer", UUID.class);
        } catch (ReflectiveOperationException ignored) {
            floodgateApi = null;
            floodgateIsFloodgatePlayer = null;
        }
    }
}
