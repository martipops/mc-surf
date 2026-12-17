package net.martipops.surf.server;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import net.martipops.surf.SurfMod;
import net.martipops.surf.core.DatapackCopies;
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
                SurfMap.parseLegacy(b.toString()); // a broken map (or a saved one, not loadable yet) is reported here, not copied
                want.put(file, b.toString());
            } catch (IOException | IllegalArgumentException ex) {
                SurfMod.LOG.warn("Datapack map {} not used: {}", id, ex.getMessage());
            }
        }
        try {
            // Under the maps folder's lock (publish, trust and take out hold it too), with the index as it is then.
            DatapackCopies.Result r = DraftSaves.store(server).locked(() -> DatapackCopies.write(dir, want, MapPublishing.library(server).index()));
            for (String f : r.refused()) {
                SurfMod.LOG.warn("Datapack map {} not used: the maps folder has a map of that name that no datapack put there", f);
            }
            if (!r.copied().isEmpty() || r.hadBefore()) SurfMod.LOG.info("Datapack maps: {}", r.copied().isEmpty() ? "none" : String.join(", ", r.copied()));
        } catch (IOException e) {
            SurfMod.LOG.warn("Can't copy datapack maps into {}: {}", dir, e.toString());
        }
    }

    /** Forget the last sync (server stop): the next server syncs again. */
    static synchronized void clear() {
        synced = null;
    }
}
