package net.martipops.surf.core;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Publishing drafts, trusting hand-put files, taking maps out: names, ids, owners, and the index matching the bytes. */
class MapLibraryTest {
    private static final UUID STEVE = UUID.fromString("0f1e2d3c-4b5a-4968-8776-655443322110"),
        ALEX = UUID.fromString("1a2b3c4d-5e6f-4a1b-9c2d-3e4f5a6b7c8d"),
        PUBLISHER = UUID.fromString("2b3c4d5e-6f7a-4b8c-9d0e-1f2a3b4c5d6e");
    private static final String MORNING = "2026-12-15T10:00:00Z", NOON = "2026-12-15T12:00:00Z";

    @TempDir
    Path tmp;
    private Path maps;
    private DraftStore drafts;
    private MapLibrary library;

    @BeforeEach
    void setUp() {
        maps = tmp.resolve("maps");
        drafts = new DraftStore(tmp.resolve("drafts"), maps);
        library = new MapLibrary(maps, drafts);
    }

    @Test
    void aPublishedMapIsTheDraftsBytesWithItsOwner() throws Exception {
        DraftStore.Saved d = drafts.save(STEVE, "surf_minecart", DraftStoreTest.build(0), MORNING);
        MapLibrary.Published p = library.publish(PUBLISHER, false, "surf_minecart", NOON);
        assertEquals(maps.resolve("surf_minecart.json"), p.file());
        assertArrayEquals(Files.readAllBytes(d.file()), Files.readAllBytes(p.file()));
        assertEquals(STEVE.toString(), p.entry().owner(), "the draft's owner, not who published it");
        assertEquals(d.map().saved.id(), p.entry().id());
        assertEquals(MapLibrary.Standing.PUBLISHED, MapLibrary.standing(maps, "surf_minecart", Files.readAllBytes(p.file())));
        assertNull(p.keptAside());
    }

    @Test
    void aFileChangedByHandIsUntrustedUntilTrusted() throws Exception {
        drafts.save(STEVE, "surf_minecart", DraftStoreTest.build(0), MORNING);
        Path f = library.publish(STEVE, true, "surf_minecart", NOON).file();
        // The same map, touched by hand (one more newline): it parses the same, but its bytes aren't the published ones.
        String edited = Files.readString(f, StandardCharsets.UTF_8) + "\n";
        Files.writeString(f, edited, StandardCharsets.UTF_8);
        assertEquals(MapLibrary.Standing.UNTRUSTED, MapLibrary.standing(maps, "surf_minecart", Files.readAllBytes(f)));
        MapIndex.Entry e = library.trust("surf_minecart");
        assertEquals(MapIndex.State.PUBLISHED, e.state(), "the same map (id): it keeps its state and owner");
        assertEquals(STEVE.toString(), e.owner());
        assertEquals(MapLibrary.Standing.PUBLISHED, MapLibrary.standing(maps, "surf_minecart", Files.readAllBytes(f)));
    }

    @Test
    void aHandPutSavedMapIsTrustedWithNoOwner() throws Exception {
        SurfMap m = drafts.save(STEVE, "surf_minecart", DraftStoreTest.build(0), MORNING).map();
        Files.createDirectories(maps);
        Files.writeString(maps.resolve("surf_hand.json"), m.encode(), StandardCharsets.UTF_8);
        assertEquals(MapLibrary.Standing.UNTRUSTED, MapLibrary.standing(maps, "surf_hand", Files.readAllBytes(maps.resolve("surf_hand.json"))));
        MapIndex.Entry e = library.trust("surf_hand");
        assertEquals(MapIndex.State.TRUSTED, e.state());
        assertEquals(MapIndex.NO_OWNER, e.owner());
        // A format 1 map needs no trust.
        Files.writeString(maps.resolve("surf_old.json"), "{\"format\":1,\"spawn\":{\"at\":[0,0,0]},\"brushes\":[]}", StandardCharsets.UTF_8);
        assertThrows(IllegalArgumentException.class, () -> library.trust("surf_old"));
    }

    @Test
    void replacingIsForTheSameMapByItsOwnerOrAnAdmin() throws Exception {
        drafts.save(STEVE, "surf_minecart", DraftStoreTest.build(0), MORNING);
        library.publish(PUBLISHER, false, "surf_minecart", MORNING);
        // Steve's own draft of his published map may change; a new version, the same id.
        drafts.save(STEVE, "surf_minecart", DraftStoreTest.build(1), NOON);
        IllegalArgumentException notOwner = assertThrows(IllegalArgumentException.class, () -> library.publish(PUBLISHER, false, "surf_minecart", NOON));
        assertTrue(notOwner.getMessage().contains("only its owner or an admin"), notOwner.getMessage());
        MapLibrary.Published again = library.publish(STEVE, false, "surf_minecart", NOON);
        assertNotNull(again.keptAside(), "the old file is kept aside");
        assertTrue(again.keptAside().getFileName().toString().startsWith("surf_minecart.json" + MapLibrary.REMOVED));
        assertEquals(List.of("surf_minecart.json"), MapFolder.list(maps), "the one kept aside isn't listed");
        assertEquals(1, library.index().entries().size());
    }

    @Test
    void aNameTheMapsFolderHasIsNotAnotherPlayersDraft() throws Exception {
        drafts.save(STEVE, "surf_minecart", DraftStoreTest.build(0), MORNING);
        library.publish(STEVE, true, "surf_minecart", MORNING);
        // Steve's draft of it is his own; nobody else may take the name (it's checked under the lock, at the write).
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
            () -> drafts.save(ALEX, "Surf_Minecart", DraftStoreTest.build(0), NOON));
        assertTrue(e.getMessage().contains("another player") || e.getMessage().contains("has a map called"), e.getMessage());
        // A map put in by hand (any map extension) takes its name too.
        Files.writeString(maps.resolve("surf_hand.bsp"), "not read");
        IllegalArgumentException hand = assertThrows(IllegalArgumentException.class, () -> drafts.save(ALEX, "surf_hand", DraftStoreTest.build(0), NOON));
        assertTrue(hand.getMessage().contains("has a map called"), hand.getMessage());
        IllegalArgumentException publish = assertThrows(IllegalArgumentException.class, () -> library.publish(ALEX, true, "surf_hand", NOON));
        assertTrue(publish.getMessage().contains("no draft"), publish.getMessage());
    }

    @Test
    void anotherMapsNameIsNeverReplaced() throws Exception {
        SurfMap other = drafts.save(ALEX, "surf_x", DraftStoreTest.build(0), MORNING).map();
        // A saved map of another id put in by hand under the name Steve then drafts... can't be drafted (the folder
        // has it), so: one trusted by hand, then a publish of a draft made before it came.
        drafts.save(STEVE, "surf_minecart", DraftStoreTest.build(0), MORNING);
        Files.createDirectories(maps);
        Files.writeString(maps.resolve("surf_minecart.json"), other.encode(), StandardCharsets.UTF_8);
        library.trust("surf_minecart");
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> library.publish(STEVE, true, "surf_minecart", NOON));
        assertTrue(e.getMessage().contains("another map"), e.getMessage());
    }

    @Test
    void aFileReplacedByHandWithAnotherMapGivesTheOldOwnerNothing() throws Exception {
        drafts.save(STEVE, "surf_minecart", DraftStoreTest.build(0), MORNING);
        Path f = library.publish(STEVE, true, "surf_minecart", MORNING).file();
        // Another map (another id) put over it by hand, and nobody trusted it.
        SurfMap other = new DraftStore(tmp.resolve("elsewhere")).save(ALEX, "surf_minecart", DraftStoreTest.build(5), MORNING).map();
        Files.writeString(f, other.encode(), StandardCharsets.UTF_8);
        drafts.save(STEVE, "surf_minecart", DraftStoreTest.build(1), NOON);
        assertRefused("another map", () -> library.publish(STEVE, false, "surf_minecart", NOON));
        assertRefused("another map", () -> library.publish(PUBLISHER, true, "surf_minecart", NOON)); // the same id, admins too
        assertRefused("isn't as it was published", () -> library.remove(STEVE, false, "surf_minecart", NOON));
        assertTrue(Files.isRegularFile(library.remove(PUBLISHER, true, "surf_minecart", NOON)), "an admin settles it");
    }

    @Test
    void aFileChangedByHandIsNotRepublishedOrTakenOutByItsOwner() throws Exception {
        drafts.save(STEVE, "surf_minecart", DraftStoreTest.build(0), MORNING);
        Path f = library.publish(STEVE, true, "surf_minecart", MORNING).file();
        Files.writeString(f, Files.readString(f, StandardCharsets.UTF_8) + "\n", StandardCharsets.UTF_8); // the same id, other bytes
        drafts.save(STEVE, "surf_minecart", DraftStoreTest.build(1), NOON);
        assertRefused("isn't as it was published", () -> library.publish(STEVE, false, "surf_minecart", NOON));
        assertRefused("isn't as it was published", () -> library.remove(STEVE, false, "surf_minecart", NOON));
        library.trust("surf_minecart"); // an admin settles it as it is: then the owner may again
        assertEquals(STEVE.toString(), library.publish(STEVE, false, "surf_minecart", NOON).entry().owner());
    }

    @Test
    void aPublishStoppedBeforeItsIndexLineIsFinishedByPublishingAgain() throws Exception {
        drafts.save(STEVE, "surf_minecart", DraftStoreTest.build(0), MORNING);
        library.publish(STEVE, true, "surf_minecart", MORNING);
        // A first publish stopped there: the file in, no line for it.
        Files.writeString(maps.resolve(MapIndex.FILE), MapIndex.HEADER + "\n");
        MapLibrary.Published first = library.publish(STEVE, false, "surf_minecart", NOON);
        assertNull(first.keptAside(), "the same bytes: nothing to keep");
        assertEquals(MapLibrary.Standing.PUBLISHED, MapLibrary.standing(maps, "surf_minecart", Files.readAllBytes(first.file())));
        // A replacement stopped there: the new file in, the old line.
        String oldLine = Files.readString(maps.resolve(MapIndex.FILE));
        byte[] next = Files.readAllBytes(drafts.save(STEVE, "surf_minecart", DraftStoreTest.build(1), NOON).file());
        Files.write(first.file(), next);
        Files.writeString(maps.resolve(MapIndex.FILE), oldLine);
        MapLibrary.Published again = library.publish(STEVE, false, "surf_minecart", NOON);
        assertEquals(MapIndex.sha256(next), again.entry().sha256());
    }

    @Test
    void keptAsideCopiesInOneSecondDontReplaceEachOther() throws Exception {
        drafts.save(STEVE, "surf_minecart", DraftStoreTest.build(0), MORNING);
        library.publish(STEVE, true, "surf_minecart", NOON);
        drafts.save(STEVE, "surf_minecart", DraftStoreTest.build(1), NOON);
        Path replaced = library.publish(STEVE, true, "surf_minecart", NOON).keptAside();
        byte[] first = Files.readAllBytes(replaced);
        Path removed = library.remove(STEVE, true, "surf_minecart", NOON);
        assertTrue(!replaced.equals(removed), replaced + " and " + removed);
        assertArrayEquals(first, Files.readAllBytes(replaced), "the copy kept first is still the first version");
    }

    @Test
    void onlySavedMapsAndUnambiguousNames() throws Exception {
        Files.createDirectories(maps);
        Files.writeString(maps.resolve("surf_old.json"), "{\"format\":1,\"spawn\":{\"at\":[0,0,0]},\"brushes\":[]}", StandardCharsets.UTF_8);
        assertRefused("isn't a saved map", () -> library.remove(STEVE, true, "surf_old", NOON));
        Files.writeString(maps.resolve("surf_two.bsp"), "x");
        Files.writeString(maps.resolve("Surf_Two.json"), "{}");
        assertRefused("2 files called", () -> library.remove(STEVE, true, "surf_two", NOON));
        assertRefused("2 files called", () -> drafts.save(STEVE, "surf_two", DraftStoreTest.build(0), NOON));
        Files.writeString(maps.resolve("surf_gz.json.gz"), "x");
        assertRefused(".json.gz doesn't load", () -> library.trust("surf_gz"));
    }

    private static void assertRefused(String says, org.junit.jupiter.api.function.Executable e) {
        IllegalArgumentException x = assertThrows(IllegalArgumentException.class, e);
        assertTrue(x.getMessage().contains(says), x.getMessage());
    }

    @Test
    void takingOutKeepsTheFileAsideAndDropsTheEntry() throws Exception {
        drafts.save(STEVE, "surf_minecart", DraftStoreTest.build(0), MORNING);
        library.publish(STEVE, true, "surf_minecart", MORNING);
        assertThrows(IllegalArgumentException.class, () -> library.remove(ALEX, false, "surf_minecart", NOON), "not Alex's");
        Path aside = library.remove(STEVE, false, "surf_minecart", NOON);
        assertTrue(Files.isRegularFile(aside));
        assertEquals(List.of(), MapFolder.list(maps));
        assertNull(library.index().get("surf_minecart"));
        // The name is free again, for anyone.
        assertEquals(DraftStore.Outcome.WRITTEN, drafts.save(ALEX, "surf_minecart2", DraftStoreTest.build(0), NOON).outcome());
    }

    @Test
    void aBrokenIndexRefusesRatherThanStartingOver() throws Exception {
        drafts.save(STEVE, "surf_minecart", DraftStoreTest.build(0), MORNING);
        Files.createDirectories(maps);
        Files.writeString(maps.resolve(MapIndex.FILE), "not an index");
        java.io.IOException e = assertThrows(java.io.IOException.class, () -> library.publish(STEVE, true, "surf_minecart", NOON));
        assertTrue(e.getMessage().contains("can't be read"), e.getMessage());
        assertEquals("not an index", Files.readString(maps.resolve(MapIndex.FILE)), "left as it was");
    }

    @Test
    void aSavedMapPlacesWithItsDestinationsExact() throws Exception {
        // A start whose reset point floats above nothing: a format 1 map would drop it; a saved one keeps it.
        SurfMap m = MapDraft.build("surf_x", "", "", "3f1c9b0e-0000-4000-8000-000000000000", new SurfMap.Made("1.4.0", Physics.MOVEMENT, MORNING, ""),
            List.of(Brush.box(0, Tracks.BUILT, 0x336699, -4, -10, -4, 4, -9, 4)),
            List.of(new Zone(Tracks.BUILT, -2, 0, -2, 2, 4, 2, 0.5, 2, 0.5, 0, Zone.Kind.START, 0, List.of(), Zone.Filter.ANY, Zone.MAIN)),
            "", V3.ZERO, 0).map();
        net.martipops.surf.core.bsp.BspImport.Result r = m.place(new V3(100, 64, 100), 3);
        assertEquals(66, r.zones().get(0).destY(), 1e-9);
        assertEquals(64, r.spawn().y, 1e-9);
    }
}
