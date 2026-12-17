package net.martipops.surf.client;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.server.level.ServerLevel;

/**
 * The map signs leg (bug hunt 2, 2026-12-15), run by the self-test after the drafts leg: server/Signs.selfCheck on the
 * integrated server, in the air over the player. A map's signs never leave air where the world had a block, and never
 * take away a block a player put where one stood. Single player only (it reads the server's blocks); on a dev server it
 * says so and passes.
 */
final class SignsTest {
    private SignsTest() {}

    static boolean ok;
    private static CompletableFuture<List<String>> check;
    private static int waited;
    /** Ticks: the server thread's answer. */
    private static final int WAIT = 20 * 10;

    /** One tick of the leg; false once it's done. */
    static boolean tick(Minecraft mc, LocalPlayer p) {
        var server = mc.getSingleplayerServer();
        if (server == null) {
            ok = true;
            SelfTest.log("signs: not checked (multiplayer: it reads the server's blocks)");
            return false;
        }
        if (check == null) {
            var dim = p.level().dimension();
            var at = p.blockPosition();
            check = CompletableFuture.supplyAsync(() -> {
                ServerLevel level = server.getLevel(dim);
                return level == null ? List.of("no server level") : net.martipops.surf.server.Signs.selfCheck(level, at);
            }, server).exceptionally(e -> List.of("the check threw " + e));
            waited = 0;
            return true;
        }
        if (!check.isDone() && ++waited < WAIT) return true;
        List<String> wrong = check.getNow(List.of("no answer from the server in " + WAIT + " ticks"));
        ok = wrong.isEmpty();
        SelfTest.log("signs: map signs over grass, water and air, and a player's own blocks: %s (%s)",
            ok ? "as they should be" : String.join("; ", wrong), ok ? "ok" : "WRONG");
        return false;
    }
}
