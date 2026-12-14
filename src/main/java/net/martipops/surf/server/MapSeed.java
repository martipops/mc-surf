package net.martipops.surf.server;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import net.martipops.surf.SurfMod;
import net.martipops.surf.core.MapFolder;
import net.martipops.surf.core.SurfMap;
import net.martipops.surf.core.Tutorial;
import net.minecraft.server.MinecraftServer;

/**
 * The maps bundled in the jar (the build copies the repo's maps/*.bsp to /mcsurf/maps/ with an index.txt), copied
 * into the game's maps folder when it has no maps yet, so a fresh instance has something to load wherever it was
 * launched from. A folder with any .bsp in it is left alone.
 */
final class MapSeed {
    private static final String BUNDLE = "/" + SurfMod.ID + "/maps/";
    private static final String INDEX = BUNDLE + "index.txt";
    private static final String PARTIAL = ".partial";

    private MapSeed() {}

    static void seed(MinecraftServer server) {
        Path dir = SurfCommands.mapsDir(server);
        boolean empty = MapFolder.list(dir).stream().noneMatch(MapFolder::isBsp); // the tutorial and datapack maps don't count
        tutorial(dir);
        if (!empty) {
            SurfMod.LOG.info("Maps folder: {}", dir);
            return;
        }
        List<String> bundled = bundled();
        int copied = 0;
        for (String name : bundled) {
            Path out = dir.resolve(name), tmp = dir.resolve(name + PARTIAL);
            try (InputStream in = MapSeed.class.getResourceAsStream(BUNDLE + name)) {
                if (in == null) continue;
                Files.copy(in, tmp, StandardCopyOption.REPLACE_EXISTING);
                Files.move(tmp, out, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                copied++;
            } catch (IOException e) {
                SurfMod.LOG.warn("Can't copy the bundled map {} to {}: {}", name, dir, e.toString());
            }
        }
        SurfMod.LOG.info("Maps folder: {} (empty; copied {} bundled map(s))", dir, copied);
    }

    /**
     * The tutorial map (core/Tutorial, built in code) is written into every maps folder: when it's missing, or when
     * it's ours (by its author) and from another version of the mod. A copy someone changed and re-signed stays.
     */
    private static void tutorial(Path dir) {
        Path out = dir.resolve(Tutorial.FILE), tmp = dir.resolve(Tutorial.FILE + PARTIAL);
        String text = Tutorial.map().encode();
        try {
            if (Files.isRegularFile(out)) {
                String have = Files.readString(out, StandardCharsets.UTF_8);
                if (have.equals(text)) return;
                try {
                    if (!Tutorial.AUTHOR.equals(SurfMap.parse(have).author)) return;
                } catch (IllegalArgumentException e) {
                    return; // not readable as a map: someone's own file, left alone
                }
            }
            Files.writeString(tmp, text, StandardCharsets.UTF_8);
            Files.move(tmp, out, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            SurfMod.LOG.info("Wrote the tutorial map {}", out);
        } catch (IOException e) {
            SurfMod.LOG.warn("Can't write the tutorial map {}: {}", out, e.toString());
        }
    }

    private static List<String> bundled() {
        List<String> names = new ArrayList<>();
        try (InputStream in = MapSeed.class.getResourceAsStream(INDEX)) {
            if (in == null) return names;
            BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            for (String line; (line = r.readLine()) != null; ) {
                line = line.trim();
                if (line.toLowerCase(java.util.Locale.ROOT).endsWith(MapFolder.EXTENSION) && !line.contains("/")) names.add(line);
            }
        } catch (IOException e) {
            SurfMod.LOG.warn("Can't read the bundled map list: {}", e.toString());
        }
        return names;
    }
}
