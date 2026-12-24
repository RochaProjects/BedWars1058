package rocha.minigames;

import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * BedWars arena definition in the exact shape the master engine
 * already uses on the owner's server (Arenas/&lt;name&gt;.yml:
 * group, minPlayers, maxInTeam, waiting.Loc, Team.&lt;color&gt;.Spawn/
 * Bed/Shop/Upgrade/Iron/Gold, generator.Diamond/Emerald), so an
 * existing arena config + world is detected and reused as-is and
 * nothing of his is converted in place. There is no generated
 * arena: the profile arenas (snow_islands/solo/trios, speedway)
 * come from the seeded defaults + the downloaded world pack.
 */
public record ArenaDef(String id, String displayName, String worldName,
                       String group, int minPlayers, int maxInTeam,
                       MinigamesConfig.Point waiting,
                       MinigamesConfig.Point spectator,
                       List<TeamDef> teams,
                       List<MinigamesConfig.Point> diamond,
                       List<MinigamesConfig.Point> emerald,
                       int yKillHeight, int maxBuildY,
                       List<String> gameRules,
                       boolean generated) {

    public record TeamDef(String id, String colorName,
                          NamedTextColor color, Material wool,
                          Material bed, MinigamesConfig.Point spawn,
                          MinigamesConfig.Point bedPoint,
                          MinigamesConfig.Point shop,
                          MinigamesConfig.Point upgrade,
                          List<MinigamesConfig.Point> iron,
                          List<MinigamesConfig.Point> gold) {
        public int capacity(int maxInTeam) {
            return Math.max(1, maxInTeam);
        }
    }

    public int capacity() {
        return teams.size() * Math.max(1, maxInTeam);
    }

    /** Problems that make this arena unplayable; empty = playable. */
    public List<String> issues() {
        List<String> issues = new ArrayList<>();
        if (teams.size() < 2) issues.add("menos de 2 times");
        for (TeamDef team : teams) {
            if (team.spawn() == null)
                issues.add("time " + team.id() + " sem Spawn");
            if (team.bedPoint() == null)
                issues.add("time " + team.id() + " sem Bed");
        }
        if (waiting == null && spectator == null)
            issues.add("sem waiting.Loc/spectator-loc");
        return issues;
    }

    public boolean playable() {
        return issues().isEmpty();
    }

    public MinigamesConfig.Point waitingPoint() {
        return waiting != null ? waiting : spectator;
    }

    public MinigamesConfig.Point spectatorPoint() {
        return spectator != null ? spectator : waiting;
    }

    // ---- legacy/master arena YAML ----

    public static ArenaDef parse(String id, String worldName,
                                 YamlConfiguration yaml) {
        List<TeamDef> teams = new ArrayList<>();
        var teamSection = yaml.getConfigurationSection("Team");
        if (teamSection != null) {
            for (String key : teamSection.getKeys(false)) {
                String base = "Team." + key;
                String colorName = text(yaml.getString(base + ".Color"),
                        key).toUpperCase(Locale.ROOT);
                teams.add(new TeamDef(
                        MinigamesConfig.normalizeId(key), colorName,
                        namedColor(colorName), wool(colorName),
                        bed(colorName),
                        point(yaml.getString(base + ".Spawn")),
                        point(yaml.getString(base + ".Bed")),
                        point(yaml.getString(base + ".Shop")),
                        point(yaml.getString(base + ".Upgrade")),
                        points(yaml.getStringList(base + ".Iron")),
                        points(yaml.getStringList(base + ".Gold"))));
            }
        }
        // Stable team order regardless of YAML key iteration order.
        teams.sort((a, b) -> Integer.compare(teamOrder(a.id()),
                teamOrder(b.id())));
        int minPlayers = Math.max(2, yaml.getInt("minPlayers", 2));
        return new ArenaDef(id,
                text(yaml.getString("display-name"), id), worldName,
                text(yaml.getString("group"), "Solo"), minPlayers,
                Math.max(1, yaml.getInt("maxInTeam", 1)),
                point(yaml.getString("waiting.Loc")),
                point(yaml.getString("spectator-loc")), teams,
                points(yaml.getStringList("generator.Diamond")),
                points(yaml.getStringList("generator.Emerald")),
                yaml.getInt("y-kill-height", -64),
                yaml.getInt("max-build-y", 320),
                // Raw "name:value" game-rules of the arena yml;
                // WorldRules falls back to the reference
                // defaults when the list is absent/empty.
                List.copyOf(yaml.getStringList("game-rules")),
                false);
    }

    private static final List<String> TEAM_ORDER = List.of(
            "red", "blue", "green", "yellow", "aqua", "white",
            "pink", "gray", "dark_gray", "dark_green", "dark_aqua",
            "dark_red", "dark_blue", "dark_purple", "gold", "black");

    static int teamOrder(String id) {
        int index = TEAM_ORDER.indexOf(id);
        return index < 0 ? TEAM_ORDER.size() : index;
    }

    static MinigamesConfig.Point point(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String[] parts = raw.replace("[", "").replace("]", "")
                .split(",");
        if (parts.length < 3) return null;
        try {
            return new MinigamesConfig.Point(
                    Double.parseDouble(parts[0].trim()),
                    Double.parseDouble(parts[1].trim()),
                    Double.parseDouble(parts[2].trim()),
                    parts.length > 3
                            ? Float.parseFloat(parts[3].trim()) : 0f,
                    parts.length > 4
                            ? Float.parseFloat(parts[4].trim()) : 0f);
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    static List<MinigamesConfig.Point> points(List<String> raw) {
        List<MinigamesConfig.Point> out = new ArrayList<>();
        if (raw != null)
            for (String value : raw) {
                MinigamesConfig.Point point = point(value);
                if (point != null) out.add(point);
            }
        return List.copyOf(out);
    }

    private static String text(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.trim();
    }

    static NamedTextColor namedColor(String colorName) {
        return switch (colorName == null ? "" : colorName) {
            case "RED", "DARK_RED" -> NamedTextColor.RED;
            case "BLUE", "DARK_BLUE" -> NamedTextColor.BLUE;
            case "GREEN", "DARK_GREEN" -> NamedTextColor.GREEN;
            case "YELLOW" -> NamedTextColor.YELLOW;
            case "AQUA", "DARK_AQUA", "CYAN" -> NamedTextColor.AQUA;
            case "PINK", "MAGENTA", "LIGHT_PURPLE" ->
                    NamedTextColor.LIGHT_PURPLE;
            case "GRAY", "DARK_GRAY", "BLACK" -> NamedTextColor.GRAY;
            case "GOLD", "ORANGE" -> NamedTextColor.GOLD;
            case "DARK_PURPLE", "PURPLE" -> NamedTextColor.DARK_PURPLE;
            default -> NamedTextColor.WHITE;
        };
    }

    static Material wool(String colorName) {
        Material material = material(colorName + "_WOOL");
        return material == null ? Material.WHITE_WOOL : material;
    }

    static Material bed(String colorName) {
        Material material = material(colorName + "_BED");
        return material == null ? Material.RED_BED : material;
    }

    private static Material material(String name) {
        try {
            return Material.valueOf(name);
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    /** Team display names PT/EN for the colors arenas actually use. */
    static final Map<String, String[]> TEAM_NAMES = Map.ofEntries(
            Map.entry("red", new String[] {"Vermelho", "Red"}),
            Map.entry("blue", new String[] {"Azul", "Blue"}),
            Map.entry("green", new String[] {"Verde", "Green"}),
            Map.entry("yellow", new String[] {"Amarelo", "Yellow"}),
            Map.entry("aqua", new String[] {"Ciano", "Aqua"}),
            Map.entry("white", new String[] {"Branco", "White"}),
            Map.entry("pink", new String[] {"Rosa", "Pink"}),
            Map.entry("gray", new String[] {"Cinza", "Gray"}),
            Map.entry("dark_gray", new String[] {"Cinza Escuro",
                    "Dark Gray"}),
            Map.entry("gold", new String[] {"Dourado", "Gold"}),
            Map.entry("black", new String[] {"Preto", "Black"}));

    public static String teamName(String teamId, boolean portuguese) {
        String[] names = TEAM_NAMES.get(teamId);
        if (names != null) return portuguese ? names[0] : names[1];
        if (teamId == null || teamId.isBlank()) return "?";
        return Character.toUpperCase(teamId.charAt(0))
                + teamId.substring(1).replace('_', ' ');
    }
}
