package rocha.minigames;

import org.bukkit.Bukkit;
import org.bukkit.event.HandlerList;
import rocha.aura.api.extension.AuraExtension;
import rocha.aura.api.extension.ExtensionContext;
import rocha.aura.api.extension.ExtensionModule;
import org.bukkit.entity.Player;

import java.util.List;

/**
 * BedWars & Minigames as a real AuraEssentials Lite extension
 * (aura-extension.properties + AuraExtension, loaded from
 * plugins/AuraEssentials/extensions/). Same descriptor id as the old
 * embedded jar (rocha-minigames) so the Lite catalog downloads,
 * updates and prunes the old jar by id. No plugin.yml load path and
 * no reflection toward the old Aura: everything goes through the
 * Lite API (sessions()/presence()/systems()).
 *
 * <p>Milestone 3 scope: lobby2 + MacePvP + BedWars classic + duel
 * playable on the host contracts, reusing the master arena/shop
 * shape inside the shell. The master branch keeps the standalone
 * engine as reference and is untouched by this branch.
 */
public final class RochaMinigamesExtension implements AuraExtension {
    private MinigameService service;
    private MinigamesMenu menu;

    @Override
    public void onEnable(ExtensionContext context) {
        if (context.sessions() == null || context.presence() == null)
            throw new IllegalStateException(
                    "Host sem contratos de sessao/presenca do Lite; "
                            + "extensao de minigames nao sobe sem eles.");
        MinigamesLang lang = new MinigamesLang(context);
        MinigamesConfig config = new MinigamesConfig(context);
        config.load();
        PlayerDataStore data = new PlayerDataStore(context, config);
        data.load();
        BedrockForms forms = new BedrockForms(context.logger());
        service = new MinigameService(context, lang, config, data,
                forms);
        menu = new MinigamesMenu(context, lang, service, forms);
        service.menu(menu);
        // World profile: host journals/restores the survival swap and
        // gates commands inside; entry world is the lobby.
        context.systems().registerWorldProfile(context.extensionId(),
                MinigameService.PROFILE_ID, "BedWars & Minigames",
                config.lobbyWorld(), config.profileWorlds(),
                allowedCommands());
        service.ensureWorlds();
        var pluginManager = Bukkit.getPluginManager();
        pluginManager.registerEvents(service, context.plugin());
        pluginManager.registerEvents(menu, context.plugin());
        pluginManager.registerEvents(service.bedwars(),
                context.plugin());
        pluginManager.registerEvents(service.bedwars().shop(),
                context.plugin());
        pluginManager.registerEvents(service.duel(), context.plugin());
        Runnable reload = () -> {
            config.reload();
            context.systems().registerWorldProfile(
                    context.extensionId(), MinigameService.PROFILE_ID,
                    "BedWars & Minigames", config.lobbyWorld(),
                    config.profileWorlds(),
                    allowedCommands());
            service.ensureWorlds();
        };
        context.registerCommand(new MinigamesCommand(lang, service,
                menu, reload, false));
        context.registerCommand(new MinigamesCommand(lang, service,
                menu, reload, true));
        context.registerModule(new ExtensionModule() {
            @Override public String id() { return "minigames"; }
            @Override public String title() {
                return lang.tr("menu.title");
            }
            @Override public String description() {
                return lang.tr("command.description");
            }
            @Override public String iconKey() { return "globe"; }
            @Override public boolean adminOnly() { return false; }
            @Override public void open(Player player) {
                menu.open(player);
            }
        });
        context.logger().info("BedWars & Minigames (extensao Lite) "
                + "carregado: lobby " + config.lobbyWorld()
                + ", MacePvP em " + config.arenaWorld()
                + ", BedWars classico (" + config.arenas().size()
                + " arena(s)) e duelo jogaveis.");
    }

    private static List<String> allowedCommands() {
        return List.of("minigames", "mg", "rmg", "bw", "bedwars",
                "entrar", "join", "reconectar", "rejoin",
                "menu", "gui", "ajuda", "help", "global", "g",
                "local", "l", "sair", "leave", "voto", "vote",
                "aceitar", "recusar", "accept", "decline",
                "duelo", "duel", "loja", "shop", "melhorias",
                "upgrades", "time", "team");
    }

    @Override
    public void onDisable(ExtensionContext context) {
        if (service != null) {
            service.shutdown();
            HandlerList.unregisterAll(service);
            HandlerList.unregisterAll(service.bedwars());
            HandlerList.unregisterAll(service.bedwars().shop());
            HandlerList.unregisterAll(service.duel());
            service = null;
        }
        if (menu != null) {
            HandlerList.unregisterAll(menu);
            menu = null;
        }
        try {
            context.systems().unregisterWorldProfile(
                    context.extensionId(), MinigameService.PROFILE_ID);
        } catch (Throwable ignored) {
            // Host also drops profiles/presence of a disabled
            // extension; the session journal stays for replay.
        }
    }
}
