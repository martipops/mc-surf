package net.martipops.surf.client;

import net.martipops.surf.ScaffoldItem;
import net.martipops.surf.core.V3;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;

/**
 * The claims leg (bug hunt 2, 2026-12-15), run by the self-test after the signs leg, in single player and on the dev
 * server: Surf Scaffold used at the sky goes through the loader's place check, so a claim mod can refuse it. With
 * /surf selftest refuseplace on (a stand-in claim: NeoForge's EntityPlaceEvent cancelled, Fabric's UseBlockCallback
 * failed) it places nothing, and the built course it's beside keeps its revision (nothing of the refused block was
 * ever seen: recheck 2026-12-15); off again, the same use places it, and the course's revision moves (so the spot is
 * in the course's blocks, and the first check meant something). Not the course part in the load test (its bots replay
 * the surf leg's course, which this would build over).
 */
final class ClaimsTest {
    private ClaimsTest() {}

    static boolean ok;
    private static int t;
    private static BlockPos at;
    private static boolean refused;
    private static String courseBefore = "";
    /** Where the player stood for the refused use: put back there for the allowed one (they slide off the ramp). */
    private static double[] stood;
    /** Ticks between the leg's steps (a command's or a use's answer, the board the server sends after). */
    private static final int GAP = 20;
    /** Ticks for a /tp to reach the client before the use from there (multiplayer too); a fall in them is a block or so. */
    private static final int TP_TICKS = 5;
    private static final int GIVE = 0, USE_REFUSED = GAP, CHECK_REFUSED = 2 * GAP, USE_ALLOWED = 3 * GAP, CHECK_ALLOWED = 4 * GAP;
    private static final int BACK = USE_ALLOWED - TP_TICKS;
    private static final float UP = -90;
    private static final int SLOT = 1;

    private static boolean withCourse() {
        return !SelfTest.LOADTEST;
    }

    /** One tick of the leg; false once it's done. */
    static boolean tick(Minecraft mc, LocalPlayer p) {
        if (t == GIVE) {
            // A built course here (start, end and ramp; the player is put on it), for the refused block to be beside.
            if (withCourse()) p.connection.sendCommand("surf selftest ramp");
            p.connection.sendCommand("item replace entity @s hotbar." + SLOT + " with mcsurf:" + ScaffoldItem.NAME);
            p.connection.sendCommand("surf selftest refuseplace on");
        }
        if (t == USE_REFUSED || t == USE_ALLOWED) {
            if (t == USE_REFUSED) {
                courseBefore = SurfClient.course();
                stood = new double[] {p.getX(), p.getY(), p.getZ()};
            }
            p.getInventory().setSelectedSlot(SLOT);
            p.setXRot(UP);
            var l = p.getLookAngle();
            at = ScaffoldItem.airTarget(new V3(p.getX(), p.getEyeY(), p.getZ()), new V3(l.x, l.y, l.z), BuildView.distance());
            mc.gameMode.useItem(p, net.minecraft.world.InteractionHand.MAIN_HAND);
        }
        if (t == CHECK_REFUSED) {
            refused = !scaffold(mc, at);
            SelfTest.log("claims: scaffold at the sky with a claim refusing players' blocks: %s at %s (%s)", refused ? "nothing" : "PLACED",
                at.toShortString(), refused ? "ok" : "WRONG");
            if (withCourse()) {
                boolean same = !courseBefore.isEmpty() && courseBefore.equals(SurfClient.course());
                refused &= same;
                SelfTest.log("claims: the course beside it: %s, %s (%s)", courseBefore.isEmpty() ? "NONE BUILT" : courseBefore,
                    same ? "the same after the refused block" : "NOW " + SurfClient.course(), same ? "ok" : "WRONG");
            }
            p.connection.sendCommand("surf selftest refuseplace off");
        }
        // Surfing, the player has slid off the ramp by now, out of the course's blocks: back where the refused use was.
        if (t == BACK && stood != null) {
            p.connection.sendCommand(String.format(java.util.Locale.ROOT, "tp @s %.3f %.3f %.3f", stood[0], stood[1], stood[2]));
        }
        if (t == CHECK_ALLOWED) {
            boolean placed = scaffold(mc, at);
            boolean moved = !withCourse() || !courseBefore.equals(SurfClient.course());
            ok = refused && placed && moved;
            SelfTest.log("claims: the same use with the claim gone: %s at %s%s (%s)", placed ? "placed" : "NOTHING", at.toShortString(),
                withCourse() ? moved ? ", and the course's revision moved (the spot is in its blocks)" : ", but the course DIDN'T MOVE (the check meant nothing)" : "",
                placed && moved ? "ok" : "WRONG");
            p.connection.sendCommand(String.format(java.util.Locale.ROOT, "setblock %d %d %d air", at.getX(), at.getY(), at.getZ()));
            p.setXRot(0);
            return false;
        }
        t++;
        return true;
    }

    private static boolean scaffold(Minecraft mc, BlockPos pos) {
        return BuiltInRegistries.BLOCK.getKey(mc.level.getBlockState(pos).getBlock()).getPath().equals(ScaffoldItem.NAME);
    }
}
