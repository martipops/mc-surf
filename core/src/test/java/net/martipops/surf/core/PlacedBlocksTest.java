package net.martipops.surf.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Bug hunt 2 (2026-12-15), block-loss audit: a map's sign took the spot of grass, snow or water and left air when the
 * map went; a player's own sign or block built where a broken map sign stood was taken away with the map.
 */
class PlacedBlocksTest {
    private static PlacedBlocks.Placed sign(int group, int x, int y, int z, String was) {
        return new PlacedBlocks.Placed(group, x, y, z, PlacedBlocks.Kind.SIGN, was);
    }

    private static PlacedBlocks.Placed support(int group, int x, int y, int z, String was) {
        return new PlacedBlocks.Placed(group, x, y, z, PlacedBlocks.Kind.SUPPORT, was);
    }

    @Test
    void whatStoodThereIsKeptThroughTheFile() {
        PlacedBlocks b = new PlacedBlocks();
        b.add(support(3, 10, 63, -5, "minecraft:water[level=0]"));
        b.add(sign(3, 10, 64, -5, "minecraft:short_grass"));
        b.add(sign(4, -30000000, -64, 29999999, PlacedBlocks.AIR));
        PlacedBlocks back = PlacedBlocks.decode(List.of(b.encode().split("\n")));
        assertEquals(b.encode(), back.encode());
        assertEquals("minecraft:water[level=0]", back.at(10, 63, -5).was());
        assertEquals(PlacedBlocks.Kind.SIGN, back.at(10, 64, -5).kind());
        assertEquals(4, back.at(-30000000, -64, 29999999).group(), "the world's corners keep apart");
    }

    @Test
    void aFileFromBeforeReadsAsSignsOverAir() {
        PlacedBlocks b = PlacedBlocks.decode(List.of("2 5 70 6 1", "2 8 70 6 0", "junk", "2 x 70 6 1", "1 2 3 4 sign"));
        assertEquals(3, b.size());
        assertEquals(PlacedBlocks.Kind.SUPPORT, b.at(5, 69, 6).kind(), "the support under the sign");
        assertEquals(PlacedBlocks.AIR, b.at(5, 69, 6).was());
        assertEquals(PlacedBlocks.Kind.SIGN, b.at(5, 70, 6).kind());
        assertNull(b.at(8, 69, 6), "no support was put there");
    }

    @Test
    void signsComeOffBeforeWhatTheyStandOnAndOnlyTheirGroups() {
        PlacedBlocks b = new PlacedBlocks();
        b.add(support(1, 0, 63, 0, PlacedBlocks.AIR));
        b.add(sign(1, 0, 64, 0, PlacedBlocks.AIR));
        b.add(sign(2, 5, 64, 0, PlacedBlocks.AIR));
        List<PlacedBlocks.Placed> gone = b.take(g -> g == 1);
        assertEquals(List.of(PlacedBlocks.Kind.SIGN, PlacedBlocks.Kind.SUPPORT), gone.stream().map(PlacedBlocks.Placed::kind).toList());
        assertTrue(b.take(g -> g == 1).isEmpty(), "taken once");
        assertFalse(b.at(5, 64, 0).removed(), "another group's stays");
        assertEquals(2, b.maxGroup(), "a group with signs keeps its number taken");
    }

    @Test
    void aRemovedBlockStaysUntilItsRestoreIsOnDisk() {
        // Found in review, 2026-12-15: the entry went before the chunk holding the restore was saved, so a crash in between
        // left the map's sign in the world with nothing to say what to put back.
        PlacedBlocks b = new PlacedBlocks();
        b.add(support(1, 0, 63, 0, "minecraft:water[level=0]"));
        b.add(sign(1, 0, 64, 0, "minecraft:short_grass"));
        b.take(g -> true);
        assertEquals(2, b.size(), "still remembered, marked removed");
        PlacedBlocks back = PlacedBlocks.decode(List.of(b.encode().split("\n")));
        assertEquals(List.of(PlacedBlocks.Kind.SIGN, PlacedBlocks.Kind.SUPPORT), back.pending().stream().map(PlacedBlocks.Placed::kind).toList());
        assertEquals("minecraft:short_grass", back.pending().get(0).was(), "what to put back survives the file");
        assertTrue(back.take(g -> true).isEmpty(), "a removed block isn't taken again");
        // A start that finds the restore on disk forgets it.
        assertTrue(back.forget(0, 64, 0));
        assertEquals(1, back.pending().size());
    }

    @Test
    void aChangeAfterTheRestoreKeepsTheRecoveryForTheStart() {
        // Recheck 2026-12-15: a block put on the restored spot dropped the removed entry at once; a crash before that
        // chunk was saved brought the map's sign back with nothing to restore it.
        PlacedBlocks b = new PlacedBlocks();
        b.add(sign(1, 0, 64, 0, "minecraft:short_grass"));
        b.take(g -> true);
        assertFalse(b.leave(0, 64, 0), "a removed spot stays removed");
        assertEquals(PlacedBlocks.State.REMOVED, b.at(0, 64, 0).state());
    }

    @Test
    void aSpotSomeoneElseChangedIsLeftUntilAStart() {
        PlacedBlocks b = new PlacedBlocks();
        b.add(sign(1, 0, 64, 0, PlacedBlocks.AIR));
        assertTrue(b.leave(0, 64, 0));
        assertFalse(b.leave(0, 64, 0));
        assertTrue(b.take(g -> true).isEmpty(), "taking the map away leaves their block alone");
        PlacedBlocks back = PlacedBlocks.decode(List.of(b.encode().split("\n")));
        assertEquals(PlacedBlocks.State.LEFT, back.at(0, 64, 0).state(), "kept through the file for the start");
        // A start finding the map's sign still there (the change never reached the disk): the map's again.
        assertTrue(back.set(0, 64, 0, PlacedBlocks.State.LIVE));
        assertEquals(1, back.take(g -> true).size());
    }

    @Test
    void aNewSignOnARemovedSpotIsTheNewOne() {
        PlacedBlocks b = new PlacedBlocks();
        b.add(sign(1, 0, 64, 0, "minecraft:short_grass"));
        b.take(g -> true);
        b.add(sign(2, 0, 64, 0, "minecraft:short_grass"));
        assertTrue(b.pending().isEmpty());
        assertEquals(2, b.take(g -> g == 2).get(0).group());
    }

    @Test
    void aFailedWriteUndoesTheTake() {
        PlacedBlocks b = new PlacedBlocks();
        b.add(sign(1, 0, 64, 0, PlacedBlocks.AIR));
        for (PlacedBlocks.Placed p : b.take(g -> true)) b.set(p.x(), p.y(), p.z(), PlacedBlocks.State.LIVE);
        assertEquals(PlacedBlocks.State.LIVE, b.at(0, 64, 0).state());
        assertEquals(1, b.take(g -> true).size(), "taken again next time");
    }
}
