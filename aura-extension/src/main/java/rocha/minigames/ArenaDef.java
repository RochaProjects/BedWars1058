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
 * nothing of his is converted in place. The generated default arena
 * uses the same record, so match code never branches on origin.
 */
public record ArenaDef(String id, String displayName, String worldName,
                       String group, int minPlayers, int maxInTeam,
                       MinigamesConfig.Point waiting,
                       MinigamesConfig.Point spectator,
                       List<TeamDef> teams,
                       List<MinigamesConfig.Point> diamond,
                       List<MinigamesConfig.Point> emerald,
                       int yKillHeight, int maxBuildY,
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
                yaml.getInt("max-build-y", 320), false);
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

    // ---- generated default arena (no manual setup to test) ----

    /**
     * Four-team solo arena around the origin of its own world. The
     * engine builds the islands from these points when the world is
     * fresh (or the fixtures are missing), so joining BedWars with
     * no arena configured is a real match, never a fake one.
     */
    public static ArenaDef defaultArena(String worldName) {
        int y = 64;
        List<TeamDef> teams = new ArrayList<>();
        // id, color, island center x/z; spawn faces the middle.
        Object[][] layout = {
                {"red", "RED", 0, 30},
                {"blue", "BLUE", 30, 0},
                {"green", "GREEN", 0, -30},
                {"yellow", "YELLOW", -30, 0},
        };
        for (Object[] row : layout) {
            String id = (String) row[0];
            String color = (String) row[1];
            int cx = (Integer) row[2];
            int cz = (Integer) row[3];
            // Forward = toward center, right = clockwise from above.
            double fx = -Math.signum(cx), fz = -Math.signum(cz);
            double rx = -fz, rz = fx;
            float yaw = (float) Math.toDegrees(Math.atan2(-fx, fz));
            teams.add(new TeamDef(id, color, namedColor(color),
                    wool(color), bed(color),
                    at(cx, y + 1, cz, yaw),
                    at(cx - fx * 4, y + 1, cz - fz * 4, yaw),
                    at(cx + fx * 2 + rx * 3, y + 1,
                            cz + fz * 2 + rz * 3, yaw + 180),
                    at(cx + fx * 2 - rx * 3, y + 1,
                            cz + fz * 2 - rz * 3, yaw + 180),
                    List.of(at(cx - fx * 4 + rx * 3, y + 1,
                            cz - fz * 4 + rz * 3, yaw)),
                    List.of(at(cx - fx * 4 + rx * 3, y + 1,
                            cz - fz * 4 + rz * 3, yaw))));
        }
        List<MinigamesConfig.Point> diamond = List.of(
                at(18, y + 1, 18, 0), at(-18, y + 1, 18, 0),
                at(18, y + 1, -18, 0), at(-18, y + 1, -18, 0));
        return new ArenaDef("default", "default", worldName, "Solo",
                2, 1, at(0, y + 19, 0, 0), at(0, y + 12, 0, 0),
                teams, diamond, List.of(at(0, y + 1, 0, 0)),
                y - 24, y + 48, true);
    }

    private static MinigamesConfig.Point at(double x, double y, double z,
                                            float yaw) {
        return new MinigamesConfig.Point(x + 0.5, y, z + 0.5, yaw, 0f);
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
