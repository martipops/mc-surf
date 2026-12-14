package net.martipops.surf.server;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.martipops.surf.SurfMod;
import net.martipops.surf.core.MapFolder;
import net.martipops.surf.core.SurfMap;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;

/**
 * Maps in datapacks: {@code data/<namespace>/mcsurf/maps/<name>.json} (docs/maps.md). Each is copied into the maps
 * folder as {@code <namespace>.<name>.json}, so it lists, loads, places and refreshes like any map there; a copy
 * whose datapack is gone is removed. Synced when the server's datapacks change (start, /reload): the resource
 * manager is then a new one.
 */
public final class DatapackMaps {
    static final String PATH = SurfMod.ID + "/maps";
    /** The copies made last time, one file name a line, in the maps folder. */
    private static final String RECORD = ".datapack-maps";
    private static final String PARTIAL = ".partial";
    private static final int MAX_MAP_CHARS = 64 << 20;

    private static ResourceManager synced;

    private DatapackMaps() {}

    /** Copies the datapacks' maps into the folder, if the datapacks changed since the last time. */
    static synchronized void sync(MinecraftServer server, Path dir) {
        ResourceManager rm = server.getResourceManager();
        if (rm == synced) return;
        synced = rm;
        Map<String, String> want = new LinkedHashMap<>();
        for (Map.Entry<Identifier, Resource> e : rm.listResources(PATH, id -> MapFolder.isSurfMap(id.getPath())).entrySet()) {
            Identifier id = e.getKey();
            String name = id.getPath().substring(PATH.length() + 1);
            if (name.contains("/")) continue; // maps sit directly in the folder
            String file = id.getNamespace() + "." + name;
            try (Reader r = e.getValue().openAsReader()) {
                StringBuilder b = new StringBuilder();
                char[] buf = new char[1 << 14];
                for (int n; (n = r.read(buf)) > 0; ) {
                    b.append(buf, 0, n);
                    if (b.length() > MAX_MAP_CHARS) throw new IOException("too large");
                }
                SurfMap.parse(b.toString()); // a broken map is reported here, not copied
                want.put(file, b.toString());
            } catch (IOException | IllegalArgumentException ex) {
                SurfMod.LOG.warn("Datapack map {} not used: {}", id, ex.getMessage());
            }
        }
        Path record = dir.resolve(RECORD);
        List<String> before = new ArrayList<>();
        try {
            if (Files.isRegularFile(record)) before.addAll(Files.readAllLines(record, StandardCharsets.UTF_8));
            for (String old : before) {
                if (!want.containsKey(old) && MapFolder.isSurfMap(old) && !old.contains("/") && !old.contains("\\")) {
                    Files.deleteIfExists(dir.resolve(old));
                }
            }
            for (Map.Entry<String, String> e : want.entrySet()) {
                Path out = dir.resolve(e.getKey());
                if (Files.isRegularFile(out) && Files.readString(out, StandardCharsets.UTF_8).equals(e.getValue())) continue;
                Path tmp = dir.resolve(e.getKey() + PARTIAL);
                Files.writeString(tmp, e.getValue(), StandardCharsets.UTF_8);
                Files.move(tmp, out, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            }
            Files.write(record, want.keySet(), StandardCharsets.UTF_8);
            if (!want.isEmpty() || !before.isEmpty()) SurfMod.LOG.info("Datapack maps: {}", want.isEmpty() ? "none" : String.join(", ", want.keySet()));
        } catch (IOException e) {
            SurfMod.LOG.warn("Can't copy datapack maps into {}: {}", dir, e.toString());
        }
    }

    /** Forget the last sync (server stop): the next server syncs again. */
    static synchronized void clear() {
        synced = null;
    }
}
