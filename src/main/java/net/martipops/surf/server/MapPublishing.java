package net.martipops.surf.server;

import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.martipops.surf.SurfMod;
import net.martipops.surf.core.MapFolder;
import net.martipops.surf.core.MapLibrary;
import net.martipops.surf.core.MapRevision;
import net.martipops.surf.net.SurfNet;
import net.martipops.surf.Platform;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/**
 * /surf map publish, trust and remove: drafts into the maps folder and out again (core/MapLibrary has the rules about
 * names, ids and owners). The right is checked here, on the server thread; the files are read and written off it,
 * under the drafts' lock, and the player is told on the server thread. Plan: docs/maps-scale-export-plan.md, V2.
 */
public final class MapPublishing {
    static final String NO_PUBLISH = "Publishing maps is for admins and publishers on this server (ask an admin: /surf role add publisher <you>)";

    private MapPublishing() {}

    static MapLibrary library(MinecraftServer server) {
        return new MapLibrary(MapFolder.under(server.getServerDirectory(), SurfMod.ID), DraftSaves.store(server));
    }

    /** /surf map publish <name>: the draft of that name (anyone's) goes live in the maps folder. */
    static int publish(ServerPlayer p, String name) {
        if (!ServerRules.mayPublish(p)) return refuse(p, NO_PUBLISH);
        UUID actor = p.getUUID();
        boolean admin = ServerRules.isAdmin(p);
        return run(p, "Publishing " + name + "...", lib -> {
            MapLibrary.Published r = lib.publish(actor, admin, name, now());
            SurfMod.LOG.info("{} published map {} (id {}, revision {}, owner {}){}", p.getName().getString(), r.entry().name(), r.entry().id(),
                r.map().revision(), r.entry().owner(), r.keptAside() == null ? "" : "; the old file kept as " + r.keptAside().getFileName());
            return "Published " + r.entry().name() + ", revision " + MapRevision.shortKey(r.map().revision()) + ": /surf load " + r.entry().name()
                + " plays it" + (r.keptAside() == null ? "." : " (the version before is kept aside as " + r.keptAside().getFileName() + ").");
        });
    }

    /** /surf map trust <name> (admins): a saved map put in by hand, as its bytes are now. */
    static int trust(ServerPlayer p, String name) {
        if (!ServerRules.isAdmin(p)) return refuse(p, "Trusting maps put in by hand is for admins");
        return run(p, "Trusting " + name + "...", lib -> {
            var e = lib.trust(name);
            SurfMod.LOG.info("{} trusted map {} (id {}, sha256 {})", p.getName().getString(), e.name(), e.id(), e.sha256());
            return "Trusted " + e.name() + " as it is now (a change to the file needs trusting again).";
        });
    }

    /** /surf map remove <name>: a saved map taken out of the maps folder (kept aside); its owner or an admin. */
    static int remove(ServerPlayer p, String name) {
        if (!ServerRules.mayPublish(p)) return refuse(p, NO_PUBLISH);
        UUID actor = p.getUUID();
        boolean admin = ServerRules.isAdmin(p);
        return run(p, "Taking out " + name + "...", lib -> {
            var aside = lib.remove(actor, admin, name, now());
            SurfMod.LOG.info("{} took map {} out of the maps folder: kept as {}", p.getName().getString(), name, aside.getFileName());
            return "Took " + name + " out of the maps folder (kept aside as " + aside.getFileName() + "; a world it's loaded in keeps its copy).";
        });
    }

    private interface Work {
        String run(MapLibrary lib) throws IOException;
    }

    /** The work off the server thread; what it says (or why not) told on it. */
    private static int run(ServerPlayer p, String starting, Work work) {
        MinecraftServer server = p.level().getServer();
        MapLibrary lib = library(server);
        UUID who = p.getUUID();
        tell(p, starting, false);
        CompletableFuture.supplyAsync(() -> {
            try {
                return new String[] {work.run(lib), ""};
            } catch (IllegalArgumentException e) {
                return new String[] {"Not done: " + e.getMessage() + ".", "refused"};
            } catch (IOException | RuntimeException e) {
                SurfMod.LOG.error("Map library change failed", e);
                return new String[] {"Not done: " + e.getMessage() + " (the server log has more).", "refused"};
            }
        }).thenAccept(said -> server.execute(() -> {
            ServerPlayer now = server.getPlayerList().getPlayer(who);
            if (now == null) return;
            tell(now, said[0], !said[1].isEmpty());
            // As a save's result too, so the save dialog and the self-test hear how it went (written: it changed the folder).
            Platform.toPlayer(now, new SurfNet.DraftResult(said[1].isEmpty(), said[1].isEmpty(), "", "", said[0]));
        }));
        return 1;
    }

    private static int refuse(ServerPlayer p, String why) {
        tell(p, why + ".", true);
        Platform.toPlayer(p, new SurfNet.DraftResult(false, false, "", "", why + "."));
        return 0;
    }

    private static String now() {
        return java.time.Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS).toString();
    }

    private static void tell(ServerPlayer p, String text, boolean refused) {
        p.sendSystemMessage(Component.literal(text).withStyle(refused ? ChatFormatting.RED : ChatFormatting.GRAY));
    }
}
