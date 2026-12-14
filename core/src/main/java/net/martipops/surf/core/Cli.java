package net.martipops.surf.core;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import net.martipops.surf.core.bsp.BspImport;
import net.martipops.surf.core.bsp.BspReader;

/** `bsp <file>`: what an import of the map would bring in. */
public final class Cli {
    public static void main(String[] args) throws Exception {
        if (args.length < 2 || !args[0].equals("bsp")) {
            System.err.println("usage: bsp <map.bsp> [scale]");
            System.exit(2);
        }
        BspReader.BspMap m = BspReader.read(Files.readAllBytes(Path.of(args[1])));
        double scale = args.length > 2 ? Double.parseDouble(args[2]) : 1.0 / 40;
        BspImport.Result ramps = BspImport.convert(m, scale, V3.ZERO, BspImport.Filter.RAMPS, 1);
        BspImport.Result all = BspImport.convert(m, scale, V3.ZERO, BspImport.Filter.ALL, 1);
        double x0 = 1e18, y0 = 1e18, z0 = 1e18, x1 = -1e18, y1 = -1e18, z1 = -1e18;
        for (Brush b : ramps.brushes()) {
            x0 = Math.min(x0, b.minX); y0 = Math.min(y0, b.minY); z0 = Math.min(z0, b.minZ);
            x1 = Math.max(x1, b.maxX); y1 = Math.max(y1, b.maxY); z1 = Math.max(z1, b.maxZ);
        }
        System.out.printf(Locale.ROOT, "version %d, %d brushes, %d entities%n", m.version(), m.brushes().size(), m.entities().size());
        System.out.printf(Locale.ROOT, "ramps: %d brushes (%d unusable); all solid: %d%n", ramps.brushes().size(), ramps.skipped(), all.brushes().size());
        System.out.printf(Locale.ROOT, "ramp bounds at scale %.4f, relative to the spawn (blocks): x %.1f..%.1f y %.1f..%.1f z %.1f..%.1f%n",
            scale, x0, x1, y0, y1, z0, z1);
        System.out.printf(Locale.ROOT, "teleports: %d%n", ramps.zones().size());
    }
}
