package net.martipops.surf.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import net.martipops.surf.core.gen.Graph;
import net.martipops.surf.core.gen.Palette;
import org.junit.jupiter.api.Test;

/** A draft takes only what players built, moved so its spawn is at the origin. */
class MapDraftTest {
    private static final String ID = "3f1c9b0e-1234-4abc-9def-0123456789ab";
    private static final SurfMap.Made MADE = new SurfMap.Made("1.4.0", Physics.MOVEMENT, "2026-12-15T10:00:00Z", "");
    private static final V3 SPAWN = new V3(100.4, 70, -49.6);

    /** A build beside a loaded map: a generated ramp, a shape, a builder start, and the map's own brush and zone. */
    private static MapDraft.Result draft() {
        List<Brush> brushes = List.of(
            Shapes.surfRamp(110, 60, -55, 150, 70, -45, true, 0x5b8fd9).withMaterial(Palette.material(Palette.DEFAULT_BLOCK))
                .withId(1, MapDraft.GENERATED),
            Brush.box(2, Tracks.BUILT, 0x336699, 96, 68, -54, 104, 69, -46),
            Brush.box(3, 7, 0x999999, 0, 0, 0, 10, 1, 10).withMaterial("brick/brickwall001a"));
        List<Zone> zones = List.of(
            new Zone(Tracks.BUILT, 96, 69, -54, 104, 73, -46, 100, 69, -50, -90, Zone.Kind.START, 0, List.of(), Zone.Filter.ANY, Zone.MAIN),
            new Zone(7, 0, 1, 0, 10, 5, 10, 5, 1, 5, 0, Zone.Kind.END, 0, List.of(), Zone.Filter.ANY, Zone.MAIN));
        String graph = Graph.decode("{\"nodes\": [{\"id\": 1, \"at\": [110, 70, -50]}, {\"id\": 2, \"at\": [150, 62, -50]}], \"links\": [[1, 2]]}")
            .encode();
        return MapDraft.build("surf_minecart", "Steve", "Four ramps.", ID, MADE, brushes, zones, graph, SPAWN, -90);
    }

    @Test
    void onlyWhatPlayersBuiltGoesIn() {
        MapDraft.Result r = draft();
        assertEquals(2, r.map().brushes.size(), "the generated ramp and the shape");
        assertEquals(1, r.map().zones.size(), "the builder's start");
        assertEquals(1, r.leftOutBrushes());
        assertEquals(1, r.leftOutZones());
        assertEquals(List.of(SurfMap.FROM_SHAPE, SurfMap.FROM_GRAPH), r.map().saved.brushFrom(), "shapes first, then generated pieces");
        String text = r.map().encode();
        assertTrue(!text.contains("brick"), "nothing of the imported map's");
        assertTrue(text.contains(Palette.DEFAULT_BLOCK), "the ramp keeps its block");
    }

    @Test
    void everythingMovesSoTheSpawnIsAtTheOrigin() {
        SurfMap m = draft().map();
        // The spawn moved by whole blocks (100, 70, -50): it keeps its fraction.
        assertEquals(0.4, m.spawn.x, 1e-9);
        assertEquals(0, m.spawn.y, 1e-9);
        assertEquals(0.4, m.spawn.z, 1e-9);
        assertEquals(-4, m.brushes.get(0).minX, 1e-9, "the shape moved with it");
        assertEquals(0, m.zones.get(0).destX(), 1e-9, "and the start's reset point");
        Graph g = Graph.decode(m.saved.graph());
        assertEquals(10, g.node(1).at().x, 1e-9, "and the graph's points");
        assertEquals(0, g.node(1).at().y, 1e-9);
    }

    @Test
    void theSameBuildGivesTheSameBytes() {
        assertEquals(draft().map().encode(), draft().map().encode());
        SurfMap back = SurfMap.parse(draft().map().encode());
        assertEquals(draft().map().revision(), back.revision());
        assertTrue(back.revisionMatches());
    }

    @Test
    void aTrackGoesOnlyWithItsStart() {
        List<Zone> zones = List.of(
            new Zone(Tracks.BUILT, 0, 0, 0, 4, 4, 4, 2, 0, 2, 0, Zone.Kind.START, 0, List.of(), Zone.Filter.ANY, Zone.MAIN),
            new Zone(Tracks.BUILT, 40, 0, 0, 44, 4, 4, 42, 0, 2, 0, Zone.Kind.END, 0, List.of(), Zone.Filter.ANY, Zone.MAIN),
            new Zone(Tracks.BUILT, 60, 0, 0, 64, 4, 4, 62, 0, 2, 0, Zone.Kind.END, 0, List.of(), Zone.Filter.ANY, 2),
            new Zone(Tracks.BUILT, 70, 0, 0, 74, 4, 4, 72, 0, 2, 0, Zone.Kind.CHECKPOINT, 1, List.of(), Zone.Filter.ANY, 2),
            new Zone(Tracks.BUILT, -50, -40, -50, 50, -30, 50, 2, 0, 2, 0, Zone.Kind.TELEPORT, 0, List.of(), Zone.Filter.ANY, Zone.MAIN));
        MapDraft.Result r = MapDraft.build("surf_x", "", "", ID, MADE, List.of(), zones, "", V3.ZERO, 0);
        assertEquals(2, r.leftOutNoStart(), "bonus 2's end and checkpoint can't go alone");
        assertEquals(List.of(Zone.Kind.START, Zone.Kind.END, Zone.Kind.TELEPORT), r.map().zones.stream().map(Zone::kind).toList());
        V3 start = MapDraft.mainStart(zones).at();
        assertEquals(List.of(2.0, 0.0, 2.0), List.of(start.x, start.y, start.z), "the main start's reset point");
        assertNull(MapDraft.mainStart(zones.subList(1, 5)));
    }

    /** A builder's reset aimed at this start: its destination and yaw copied, as ZoneBlocks makes one. */
    private static Zone resetTo(Zone start, double x) {
        return new Zone(Tracks.BUILT, x, -10, -5, x + 10, -8, 5, start.destX(), start.destY(), start.destZ(), start.yaw(), Zone.Kind.TELEPORT,
            Zone.TO_DEST);
    }

    private static Zone start(int group, int track, double x) {
        return new Zone(group, x, 0, 0, x + 4, 4, 4, x + 2, 1, 2, 90, Zone.Kind.START, 0, List.of(), Zone.Filter.ANY, track);
    }

    @Test
    void aResetGoesOnlyWithAStartOfTheDraft() {
        Zone mapStart = start(7, Zone.MAIN, 500), builtBonus = start(Tracks.BUILT, 1, 0);
        List<Zone> mixed = List.of(mapStart, builtBonus, resetTo(mapStart, 480), resetTo(builtBonus, 20));
        MapDraft.Result r = MapDraft.build("surf_x", "", "", ID, MADE, List.of(), mixed, "", V3.ZERO, 0);
        assertEquals(1, r.leftOutResets(), "the reset aimed at the loaded map's start");
        assertEquals(List.of(Zone.Kind.START, Zone.Kind.TELEPORT), r.map().zones.stream().map(Zone::kind).toList(), "the bonus and its reset");
        assertEquals(2, r.map().zones.get(1).destX(), 1e-9, "aimed at the bonus start's reset point");
        assertTrue(!r.map().encode().contains("502"), "nothing of the map's start's place");
        // The map unloaded (or the server restarted without it): its start is gone, the reset still points there.
        MapDraft.Result after = MapDraft.build("surf_x", "", "", ID, MADE, List.of(), List.of(builtBonus, resetTo(mapStart, 480)), "", V3.ZERO, 0);
        assertEquals(1, after.leftOutResets());
        assertEquals(1, after.map().zones.size());
    }

    @Test
    void aRestartsOrderSavesTheSameBytes() {
        // Generated pieces come back from the graph after a restart in another order than the edits made them.
        Brush shape = Brush.box(9, Tracks.BUILT, 0x336699, 96, 68, -54, 104, 69, -46);
        Brush a = Shapes.surfRamp(110, 60, -55, 150, 70, -45, true, 0x5b8fd9).withId(1, MapDraft.GENERATED);
        Brush b = Shapes.surfRamp(150, 50, -55, 190, 60, -45, true, 0x5b8fd9).withId(2, MapDraft.GENERATED);
        List<Zone> zones = List.of(new Zone(Tracks.BUILT, 96, 69, -54, 104, 73, -46, 100, 69, -50, -90, Zone.Kind.START, 0, List.of(),
            Zone.Filter.ANY, Zone.MAIN));
        String before = MapDraft.build("surf_x", "", "", ID, MADE, List.of(a, shape, b), zones, "", SPAWN, 0).map().encode();
        String after = MapDraft.build("surf_x", "", "", ID, MADE, List.of(shape, b, a), zones, "", SPAWN, 0).map().encode();
        assertEquals(before, after);
    }

    @Test
    void namesAreChecked() {
        assertNull(MapDraft.nameRefusal("surf_minecart"));
        assertNotNull(MapDraft.nameRefusal("Surf Minecart"));
        assertNotNull(MapDraft.nameRefusal("built-overworld"), "a built course's name");
        assertNotNull(MapDraft.nameRefusal("../maps"));
        assertNotNull(MapDraft.nameRefusal(""));
    }
}
