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
 * <p>Restored old profile process: the same world pack is
 * provisioned from the same GitLab asset at boot (lobby2 built,
 * minigames wild arenas, snow_islands/solo/trios, speedway), the
 * old defaults are seeded without overwriting owner edits, and
 * the lobby2 default NPCs are seeded create-if-absent, each to
 * its real mode. Only the approved new pieces stay new: the Lite
 * contracts (session/profile, contextual tab, layered nametag)
 * and the individual scoreboard. The master branch keeps the
 * standalone engine as reference and is untouched.
 */
public final class RochaMinigamesExtension implements AuraExtension {
    static final String VERSION = "2.3.1";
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
        config.load(); // seeds old defaults, never overwrites
        // Old boot order: provision the profile worlds (same pack,
        // same URL, SHA checked) before profile/arenas/NPCs, so a
        // first boot with only the slim jar ends with real worlds
        // and no manual step. Failure keeps boot alive; the mode
        // stays unavailable PT/EN, never a fabricated platform.
        ProfileWorlds.Result worlds =
                new ProfileWorlds(context, config).provision();
        config.detectArenas();
        PlayerDataStore data = new PlayerDataStore(context, config);
        data.load();
        // Publish the frozen historical kill/death baseline to
        // the host: frozen into stats.yml on this version's first
        // activation, republished unchanged on every boot. New
        // events are measured by the host itself, never resent
        // as a growing total.
        int publishedBaseline = data.publishFrozenBaseline();
        if (publishedBaseline > 0)
            context.logger().info("Baseline historico de stats "
                    + "de minigame publicado ao host: "
                    + publishedBaseline + " jogador(es).");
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
        DefaultNpcs.seed(context);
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
            new ProfileWorlds(context, config).provision();
            config.detectArenas();
            context.systems().registerWorldProfile(
                    context.extensionId(), MinigameService.PROFILE_ID,
                    "BedWars & Minigames", config.lobbyWorld(),
                    config.profileWorlds(),
                    allowedCommands());
            service.ensureWorlds();
            DefaultNpcs.seed(context);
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
        // Ready means LOADED, not just present on disk: a world
        // ensureWorlds could not open is reported unavailable.
        java.util.Set<String> loadedWorlds = new java.util.LinkedHashSet<>();
        java.util.Set<String> unavailableWorlds =
                new java.util.LinkedHashSet<>(worlds.unavailable());
        for (String name : worlds.ready())
            if (Worlds.resolve(name) != null) loadedWorlds.add(name);
            else unavailableWorlds.add(name);
        context.logger().info("BedWars & Minigames (extensao Lite) "
                + "carregado: mundos do perfil prontos "
                + loadedWorlds + (unavailableWorlds.isEmpty()
                        ? "" : ", indisponiveis "
                                + unavailableWorlds)
                + "; BedWars (" + config.arenas().size()
                + " arena(s) reais), FFA Mace/NoDebuff/Axe e duelo "
                + "nas arenas wild.");
    }

    /**
     * Member navigation inside the profile: minigame commands,
     * worlds menu and the way back out. The old lobby2 never
     * trapped a member (or OP) without /mundos, /spawn, /menu;
     * only survival-economy style commands stay gated, and the
     * host lets OP/admin through regardless.
     */
    static List<String> allowedCommands() {
        return List.of("minigames", "mg", "rmg", "bw", "bedwars",
                "entrar", "join", "reconectar", "rejoin",
                "menu", "gui", "ajuda", "help", "global", "g",
                "local", "l", "sair", "leave", "voto", "vote",
                "aceitar", "recusar", "accept", "decline",
                "duelo", "duel", "loja", "shop", "melhorias",
                "upgrades", "time", "team",
                "mundos", "mundo", "world", "worlds",
                "spawn", "lobby", "survival", "rtp",
                "stats", "estatisticas", "statistics",
                "msg", "tell", "r", "responder", "reply",
                "party", "grupo", "clan", "cla");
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
