package rocha.minigames;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import rocha.aura.api.extension.ExtensionContext;
import rocha.aura.api.npc.NpcApi;

import java.io.File;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Lobby2 default NPCs, exactly as the old profile seeded them
 * (master defaults/aura/npcs.yml: BedWars/Mace PvP/Axe PvP/
 * NoDebuff skins + Mundos model, positions, yaw, gradient title +
 * "Clique para Entrar" hologram), seeded create-if-absent through
 * the Lite NPC contract: reboot never duplicates, an owner-edited
 * NPC is never overwritten. Click destinations are the real modes:
 * BedWars opens the Solo/Duplas/Trios selector, each FFA NPC enters
 * its wild arena, Mundos opens the worlds menu. The dev-residue
 * placeholder entry in world {@code world} is not restored.
 */
final class DefaultNpcs {
    private DefaultNpcs() {}

    /** Old action type -> click command in the Lite extension. */
    static final Map<String, String> ACTION_COMMANDS = Map.of(
            "bedwars", "minigames bedwars",
            "mace_pvp", "minigames macepvp",
            "axe_pvp", "minigames axepvp",
            "nodebuff", "minigames nodebuff");

    /** Default NPC id -> current command, Mundos included. */
    static final Map<String, String> COMMAND_BY_ID = Map.of(
            "bedwars", "minigames bedwars",
            "macepvp", "minigames macepvp",
            "axepvp", "minigames axepvp",
            "nodebuff", "minigames nodebuff",
            "model_npc_hive_region", "minigames mundos");

    /**
     * Known-broken actions an installed default may still carry
     * (legacy migration grammar, bare alias, old gui route).
     * Only these are repaired; any other owner command stays.
     */
    static final Map<String, List<String>> STALE_BY_ID = Map.of(
            "bedwars", List.of("", "bedwars", "bw", "menu",
                    "minigames", "rmg"),
            "macepvp", List.of("", "rmg modo mace_pvp",
                    "minigames modo mace_pvp", "mace_pvp", "macepvp"),
            "axepvp", List.of("", "rmg modo axe_pvp",
                    "minigames modo axe_pvp", "axe_pvp", "axepvp"),
            "nodebuff", List.of("", "rmg modo nodebuff",
                    "minigames modo nodebuff", "nodebuff"),
            "model_npc_hive_region", List.of("", "gui mundos",
                    "/gui mundos", "mundos"));

    static List<NpcApi.Definition> definitions() {
        List<NpcApi.Definition> out = new ArrayList<>();
        try (InputStream input = DefaultNpcs.class.getClassLoader()
                .getResourceAsStream("defaults/aura/npcs.yml")) {
            if (input == null) return out;
            YamlConfiguration yaml = YamlConfiguration.loadConfiguration(
                    new InputStreamReader(input,
                            StandardCharsets.UTF_8));
            ConfigurationSection npcs = yaml
                    .getConfigurationSection("npcs");
            if (npcs == null) return out;
            for (String id : npcs.getKeys(false)) {
                ConfigurationSection npc = npcs
                        .getConfigurationSection(id);
                if (npc == null) continue;
                String world = npc.getString("world", "");
                // Placeholder dev residue (world "world", title
                // "NPC") is not a profile default.
                if (!"lobby2".equalsIgnoreCase(world)) continue;
                String actionType = npc.getString("action.type", "")
                        .trim().toLowerCase(Locale.ROOT);
                String command = COMMAND_BY_ID.get(
                        npc.getString("id", id));
                if (command == null)
                    command = ACTION_COMMANDS.get(actionType);
                if (command == null)
                    command = npc.getString("action.value", "");
                out.add(new NpcApi.Definition(
                        npc.getString("id", id), world,
                        npc.getDouble("x"), npc.getDouble("y"),
                        npc.getDouble("z"),
                        (float) npc.getDouble("yaw"),
                        (float) npc.getDouble("pitch"),
                        npc.getString("skin.name", ""),
                        npc.getString("skin.textureUrl", ""),
                        npc.getString("skin.capeUrl", ""),
                        npc.getBoolean("skin.slim", false),
                        npc.getString("text.title", id),
                        npc.getString("text.description", ""),
                        npc.getBoolean("text.useModShortcut", true),
                        command,
                        npc.getString("model.entity", "")));
            }
        } catch (Exception ignored) {
            // Seeding failure is logged by seed(); definitions stay
            // whatever was parsed before the failure.
        }
        return out;
    }

    static void seed(ExtensionContext context) {
        NpcApi api = null;
        try {
            api = context.npcs();
        } catch (Throwable ignored) { /* older host */ }
        if (api == null) {
            context.logger().warning("[npc] Host sem contrato de "
                    + "NPC; NPCs padrao do lobby2 nao semeados / host "
                    + "without NPC contract, lobby NPCs not seeded.");
            return;
        }
        for (NpcApi.Definition definition : definitions()) {
            NpcApi.Result result = api.createIfAbsent(definition);
            if (result == NpcApi.Result.CREATED)
                context.logger().info("[npc] NPC padrao criado: "
                        + definition.id() + " em "
                        + definition.world() + ".");
            else if (result == NpcApi.Result.REFUSED)
                context.logger().warning("[npc] NPC padrao recusado: "
                        + definition.id() + ".");
            else if (result == NpcApi.Result.ALREADY_EXISTS) {
                // Installed/migrated default: repair only a known
                // stale action to the current command; position,
                // skin, title and owner commands are preserved.
                String command = COMMAND_BY_ID.get(definition.id());
                List<String> stale = STALE_BY_ID.get(definition.id());
                if (command != null && stale != null
                        && api.repairClickCommand(definition.id(),
                                stale, command))
                    context.logger().info("[npc] NPC padrao "
                            + definition.id()
                            + ": acao reparada para '" + command
                            + "'.");
            }
        }
    }

    /** Seeded copy path (owner reference; seeding reads the jar). */
    static File seededFile(ExtensionContext context) {
        return new File(context.dataFolder(), "defaults/aura/npcs.yml");
    }
}
