package rocha.minigames;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Bedrock sidebar lines, restored exactly from the owner's
 * BedrockSidebarHud (master/old archive): compact chips only, no
 * extra lines. The Java sidebar keeps its full original layout;
 * these lines travel through SidebarContent.withBedrockLines and
 * the host renders them for Bedrock players only.
 *
 * <p>The objective display name is {@link #OBJECTIVE_DISPLAY}.
 * The Lite SidebarContent contract carries bedrock lines but no
 * bedrock title/objective field, so the host must use this
 * objective name for the Bedrock board when bedrock lines are
 * present; the extension cannot set it without also renaming the
 * Java board.
 */
final class BedrockSidebar {
    static final String OBJECTIVE_DISPLAY = "rocha.bedwars/ui";

    private static final String SWORD = "\uE284";
    private static final String TIMER = "\uE282";
    private static final String LEVEL = "\uE28C";

    private BedrockSidebar() {}

    /** One arena team as the bed-glyph row sees it. */
    record TeamBed(String colorName, boolean bedAlive) {}

    /** lobby2: level chip only. */
    static List<String> lobby(int level) {
        return List.of("§f" + LEVEL + " §fNivel §a" + level);
    }

    /** Waiting room: player count + waiting chip only. */
    static List<String> waiting(int players, int maxPlayers) {
        return List.of("§f" + players + "/" + maxPlayers,
                "§eAguardando jogadores");
    }

    /**
     * Starting/playing/ending: kills, one bed glyph per arena
     * team, timer and the viewer's team square. A spectator has
     * no team square (§7); a viewer without a team gets §e,
     * exactly as the reference formatTeamChip.
     */
    static List<String> match(int kills, List<TeamBed> teams,
                              String timer, String teamColorName,
                              boolean spectator) {
        List<String> lines = new ArrayList<>(4);
        lines.add("§e" + SWORD + " §f" + kills);
        lines.add(bedRow(teams));
        lines.add("§e" + TIMER + " §f" + timer);
        lines.add(spectator ? "§7■"
                : teamColorName == null ? "§e■"
                : chatCode(teamColorName) + "■");
        return List.copyOf(lines);
    }

    /** "§f<glyph> §f<glyph> ..." in arena team order. */
    static String bedRow(List<TeamBed> teams) {
        StringBuilder out = new StringBuilder();
        if (teams != null)
            for (TeamBed team : teams) {
                if (out.length() > 0) out.append(' ');
                out.append("§f").append(bedGlyph(
                        team.colorName(), !team.bedAlive()));
            }
        return out.toString();
    }

    /** Exact intact/broken bed glyphs of the reference HUD. */
    static String bedGlyph(String colorName, boolean broken) {
        return switch (normalize(colorName)) {
            case "AQUA" -> broken ? "\uE2D1" : "\uE2D0";
            case "BLUE" -> broken ? "\uE2D3" : "\uE2D2";
            case "WHITE", "GRAY", "DARK_GRAY" ->
                    broken ? "\uE2D5" : "\uE2D4";
            case "GREEN", "DARK_GREEN" ->
                    broken ? "\uE2D7" : "\uE2D6";
            case "PINK" -> broken ? "\uE2D9" : "\uE2D8";
            case "RED" -> broken ? "\uE2DD" : "\uE2DC";
            case "YELLOW" -> broken ? "\uE2DF" : "\uE2DE";
            default -> "■";
        };
    }

    /** TeamColor.chat() of the reference, as a § code. */
    static String chatCode(String colorName) {
        return switch (normalize(colorName)) {
            case "RED" -> "§c";
            case "BLUE" -> "§9";
            case "GREEN" -> "§a";
            case "DARK_GREEN" -> "§2";
            case "YELLOW" -> "§e";
            case "AQUA" -> "§b";
            case "PINK" -> "§d";
            case "GRAY" -> "§7";
            case "DARK_GRAY" -> "§8";
            default -> "§f";
        };
    }

    private static String normalize(String colorName) {
        return colorName == null ? ""
                : colorName.trim().toUpperCase(Locale.ROOT);
    }
}
