package com.andrei1058.bedwars.levels;

import com.andrei1058.bedwars.levels.internal.PlayerLevel;
import org.bukkit.entity.Player;

public final class LevelGlyphs {
    private static final String[] GLYPHS = {"\uE808", "\uE807", "\uE805", "\uE806", "\uE804", "\uE814"};

    private LevelGlyphs() {
    }

    /** Tier do glyph por nivel: 0..5 (mesmos cortes de {@link #forPlayer}). */
    public static int tierForPlayer(Player player) {
        PlayerLevel level = player == null ? null : PlayerLevel.getLevelByPlayer(player.getUniqueId());
        if (level == null) return 0;

        int value = level.getLevel();
        if (value >= 50) return 5;
        if (value >= 35) return 4;
        if (value >= 20) return 3;
        if (value >= 10) return 2;
        if (value >= 5) return 1;
        return 0;
    }

    public static String forTier(int tier) {
        if (tier < 0 || tier >= GLYPHS.length) return GLYPHS[0];
        return GLYPHS[tier];
    }

    public static String forPlayer(Player player) {
        return forTier(tierForPlayer(player));
    }
}
