package rocha.minigames;

import org.bukkit.Bukkit;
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
            case "mundos", "worlds", "mundo", "world" ->
                    service.openWorlds(player);
            // Legacy NPC grammar from the old profile.
            case "modo", "mode" -> {
                if (args.size() >= 2) enterMode(player, args.get(1));
                else menu.open(player);
            }
            case "lobby", "lobby2" -> service.enterLobby(player);
            case "bedwars", "bw" -> service.enterBedwars(player,
                    args.size() >= 2 ? args.get(1) : null);
            case "duelo", "duel" -> duel(player, args);
            case "loja", "shop" -> service.bedwars().shop()
                    .openShop(player);
            case "melhorias", "upgrades" -> service.bedwars().shop()
                    .openUpgrades(player);
            case "time", "team" -> service.bedwars()
                    .openTeamSelector(player);
            case "sair", "leave", "exit" ->
                    service.leaveMatchOrSurvival(player);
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

    /**
     * Old duel entry: kit mode first (mace/nodebuff/axe), then
     * queue or a challenged player. "duelo <jogador>" still works
     * with the Mace kit, as does aceitar/recusar/fila.
     */
    private void duel(Player player, List<String> args) {
        if (args.size() < 2) {
            service.enterDuel(player);
            return;
        }
        String arg = args.get(1);
        switch (arg.toLowerCase(Locale.ROOT)) {
            case "aceitar", "accept" -> service.duel()
                    .answerInvite(player, true);
            case "recusar", "decline", "negar" -> service.duel()
                    .answerInvite(player, false);
            case "fila", "queue" -> service.ensureInside(player,
                    () -> service.duel().joinQueue(player));
            case "mace", "macepvp", "nodebuff", "axe", "axepvp" -> {
                String kit = DuelEngine.normalizeKit(arg);
                if (args.size() < 3) {
                    service.ensureInside(player, () ->
                            service.duel().openSelector(player, kit));
                    return;
                }
                String next = args.get(2);
                if (next.equalsIgnoreCase("fila")
                        || next.equalsIgnoreCase("queue"))
                    service.ensureInside(player, () ->
                            service.duel().joinQueue(player, kit));
                else {
                    Player target = Bukkit.getPlayerExact(next);
                    if (target == null)
                        player.sendMessage(
                                lang.tr("duel.target-offline"));
                    else service.ensureInside(player, () ->
                            service.duel().challenge(player, target,
                                    kit));
                }
            }
            default -> {
                Player target = Bukkit.getPlayerExact(arg);
                if (target == null)
                    player.sendMessage(lang.tr("duel.target-offline"));
                else service.duel().challenge(player, target);
            }
        }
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
            case "savekit", "salvarkit" -> service.adminSaveKit(
                    player, args.size() >= 3
                            ? DuelEngine.normalizeKit(args.get(2))
                            : MinigameService.MODE_MACE);
            case "savekitduel", "salvarkitduelo" ->
                    service.adminSaveDuelKit(player);
            case "forcestart", "forcarinicio" ->
                    service.adminForceStart(player);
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
                    ? List.of("menu", "lobby", "macepvp", "nodebuff",
                            "axepvp", "bedwars", "duelo", "loja",
                            "melhorias", "time", "sair", "stats", "mundos",
                            "reconectar", "ajuda")
                    : List.of("menu", "lobby", "macepvp", "nodebuff",
                            "axepvp", "bedwars", "duel", "shop",
                            "upgrades", "team", "leave", "stats", "worlds",
                            "rejoin", "help"));
            if (MinigameService.isAdmin(player)) words.add("admin");
            return filter(words, last(args));
        }
        if (args.size() == 2
                && (args.get(0).equalsIgnoreCase("duelo")
                        || args.get(0).equalsIgnoreCase("duel"))) {
            List<String> words = new ArrayList<>(pt
                    ? List.of("aceitar", "recusar", "fila", "macepvp",
                            "nodebuff", "axepvp")
                    : List.of("accept", "decline", "queue", "macepvp",
                            "nodebuff", "axepvp"));
            for (Player online : Bukkit.getOnlinePlayers())
                if (!online.equals(player))
                    words.add(online.getName());
            return filter(words, last(args));
        }
        if (args.size() == 2
                && (args.get(0).equalsIgnoreCase("bedwars")
                        || args.get(0).equalsIgnoreCase("bw"))) {
            List<String> words = new ArrayList<>(pt
                    ? List.of("solo", "duplas", "trios")
                    : List.of("solo", "doubles", "trios"));
            service.bedwarsArenas().forEach(def ->
                    words.add(def.id()));
            return filter(words, last(args));
        }
        if (args.size() == 2
                && args.get(0).equalsIgnoreCase("admin")
                && MinigameService.isAdmin(player))
            return filter(List.of("reload", "savekit", "savekitduel",
                    "forcestart", "setlobby", "setspawn"),
                    last(args));
        if (args.size() == 3
                && (args.get(0).equalsIgnoreCase("duelo")
                        || args.get(0).equalsIgnoreCase("duel")))
            return filter(playerNames(player, pt), last(args));
        if (args.size() == 3
                && args.get(0).equalsIgnoreCase("admin")
                && (args.get(1).equalsIgnoreCase("savekit")
                        || args.get(1).equalsIgnoreCase("salvarkit"))
                && MinigameService.isAdmin(player))
            return filter(List.of("macepvp", "nodebuff", "axepvp",
                    "duel"), last(args));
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

    private List<String> playerNames(Player player, boolean pt) {
        List<String> words = new ArrayList<>(
                List.of(pt ? "fila" : "queue"));
        for (Player online : Bukkit.getOnlinePlayers())
            if (!online.equals(player)) words.add(online.getName());
        return words;
    }

    private List<String> modeWords(boolean pt) {
        return pt ? List.of("lobby", "macepvp", "nodebuff", "axepvp",
                        "bedwars", "duelo")
                : List.of("lobby", "macepvp", "nodebuff", "axepvp",
                        "bedwars", "duel");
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
