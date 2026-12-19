package rocha.minigames;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

/**
 * Backup-before-convert for the Marco 3 migration: legacy BedWars /
 * RochaMinigames files are copied (never moved, never edited) into
 * extensions/data/rocha-minigames/backups/&lt;label&gt;/ before the
 * extension adopts anything from them, and a plain-text report says
 * what migrated, what did not and where the originals still are.
 * Running it again with the same label copies nothing twice.
 */
final class MigrationBackup {
    private MigrationBackup() {}

    record Result(File folder, List<String> copied,
                  boolean alreadyDone) {}

    /**
     * Copies each existing file under backups/&lt;label&gt;/ keeping
     * the last two path segments (folder/file) so same-named files
     * from different legacy folders do not collide.
     */
    static Result backupOnce(File dataFolder, String label,
                             List<File> sources) throws IOException {
        File folder = new File(new File(dataFolder, "backups"), label);
        File marker = new File(folder, ".done");
        if (marker.isFile())
            return new Result(folder, List.of(), true);
        Files.createDirectories(folder.toPath());
        List<String> copied = new ArrayList<>();
        for (File source : sources) {
            if (source == null || !source.isFile()) continue;
            String parent = source.getParentFile() == null ? "legacy"
                    : source.getParentFile().getName();
            Path target = folder.toPath().resolve(parent)
                    .resolve(source.getName());
            Files.createDirectories(target.getParent());
            Files.copy(source.toPath(), target,
                    StandardCopyOption.REPLACE_EXISTING);
            copied.add(source.getPath());
        }
        Files.writeString(marker.toPath(), "ok\n",
                StandardCharsets.UTF_8);
        return new Result(folder, copied, false);
    }

    /** Writes the human-readable migration report next to the data. */
    static void writeReport(File dataFolder, List<String> lines)
            throws IOException {
        Files.createDirectories(dataFolder.toPath());
        Files.write(new File(dataFolder, "migration-report.txt")
                        .toPath(),
                lines, StandardCharsets.UTF_8);
    }
}
