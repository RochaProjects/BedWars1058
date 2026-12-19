package rocha.minigames;

import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import rocha.aura.api.extension.ExtensionCommand;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * /minigames (aliases mg, rmg, bw) plus /entrar for the reference
 * entry habit. PT and EN words are both accepted; TabComplete offers
 * only the server language's words and only what the sender may use
 * (admin subcommands hidden without the admin permission).
 */
public final class MinigamesCommand implements ExtensionCommand {
    private final MinigamesLang lang;
    private final MinigameService service;
    private final MinigamesMenu menu;
    private final Runnable reload;
    private final boolean entryAlias;

    public MinigamesCommand(MinigamesLang lang, MinigameService service,
                            MinigamesMenu menu, Runnable reload,
                            boolean entryAlias) {
        this.lang = lang;
        this.service = service;
        this.menu = menu;
        this.reload = reload;
        this.entryAlias = entryAlias;
    }

    @Override public String name() {
        return entryAlias ? "entrar" : "minigames";
    }
    @Override public List<String> aliases() {
        return entryAlias ? List.of("join")
                : List.of("mg", "rmg", "bw", "bedwars");
    }
    @Override public boolean playerOnly() { return true; }
    @Override public String description() {
        return lang.tr("command.description");
    }

    @Override
    public boolean execute(CommandSender sender, String label,
                           String[] rawArgs) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(lang.tr("command.player-only"));
            return true;
        }
        List<String> args = rawArgs == null
                ? List.of() : List.of(rawArgs);
        if (entryAlias) {
            if (args.isEmpty()) {
                service.enterLobby(player);
                return true;
            }
            return enterMode(player, args.get(0));
        }
        if (args.isEmpty()) {
            menu.open(player);
            return true;
        }
        String sub = args.get(0).toLowerCase(Locale.ROOT);
        switch (sub) {
            case "menu" -> menu.open(player);
            case "lobby", "lobby2" -> service.enterLobby(player);
            case "sair", "leave", "exit" ->
                    service.leaveToSurvival(player);
            case "stats", "estatisticas", "statistics" ->
                    service.sendStats(player);
            case "reconectar", "rejoin", "reconnect" ->
                    service.rejoin(player);
            case "admin" -> admin(player, args);
            case "ajuda", "help" ->
                    player.sendMessage(lang.tr("command.usage"));
            default -> {
                return enterMode(player, sub);
            }
        }
        return true;
    }

    private boolean enterMode(Player player, String raw) {
        var mode = service.modes().byId(raw);
        if (mode == null) {
            player.sendMessage(lang.tr("command.unknown-mode",
                    "mode", raw));
            player.sendMessage(lang.tr("command.usage"));
            return true;
        }
        mode.enter(player);
        return true;
    }

    private void admin(Player player, List<String> args) {
        if (!MinigameService.isAdmin(player)) {
            player.sendMessage(lang.tr("command.no-permission"));
            return;
        }
        if (args.size() < 2) {
            player.sendMessage(lang.tr("admin.usage"));
            return;
        }
        switch (args.get(1).toLowerCase(Locale.ROOT)) {
            case "reload", "recarregar" -> {
                reload.run();
                player.sendMessage(lang.tr("admin.reloaded"));
            }
            case "savekit", "salvarkit" -> service.adminSaveKit(player);
            case "setlobby" -> service.adminSetLobby(player);
            case "setspawn" -> {
                int index = parseIndex(args.size() >= 3
                        ? args.get(2) : "");
                if (index < 1 || index > 14)
                    player.sendMessage(lang.tr("admin.usage"));
                else service.adminSetSpawn(player, index);
            }
            default -> player.sendMessage(lang.tr("admin.usage"));
        }
    }

    private int parseIndex(String raw) {
        try {
            return Integer.parseInt(raw.trim());
        } catch (Exception ex) {
            return -1;
        }
    }

    @Override
    public List<String> tabComplete(CommandSender sender, String label,
                                    String[] rawArgs) {
        if (!(sender instanceof Player player)) return List.of();
        List<String> args = rawArgs == null
                ? List.of() : List.of(rawArgs);
        boolean pt = lang.portuguese();
        if (entryAlias) {
            if (args.size() <= 1)
                return filter(modeWords(pt), last(args));
            return List.of();
        }
        if (args.size() <= 1) {
            List<String> words = new ArrayList<>(pt
                    ? List.of("menu", "lobby", "macepvp", "bedwars",
                            "sair", "stats", "reconectar", "ajuda")
                    : List.of("menu", "lobby", "macepvp", "bedwars",
                            "leave", "stats", "rejoin", "help"));
            if (MinigameService.isAdmin(player)) words.add("admin");
            return filter(words, last(args));
        }
        if (args.size() == 2
                && args.get(0).equalsIgnoreCase("admin")
                && MinigameService.isAdmin(player))
            return filter(List.of("reload", "savekit", "setlobby",
                    "setspawn"), last(args));
        if (args.size() == 3
                && args.get(0).equalsIgnoreCase("admin")
                && args.get(1).equalsIgnoreCase("setspawn")
                && MinigameService.isAdmin(player)) {
            List<String> indexes = new ArrayList<>();
            for (int i = 1; i <= 14; i++)
                indexes.add(Integer.toString(i));
            return filter(indexes, last(args));
        }
        return List.of();
    }

    private List<String> modeWords(boolean pt) {
        return pt ? List.of("lobby", "macepvp", "bedwars", "duelo")
                : List.of("lobby", "macepvp", "bedwars", "duel");
    }

    private String last(List<String> args) {
        return args.isEmpty() ? ""
                : args.get(args.size() - 1).toLowerCase(Locale.ROOT);
    }

    private List<String> filter(List<String> words, String prefix) {
        return words.stream()
                .filter(word -> word.startsWith(prefix)).toList();
    }
}
