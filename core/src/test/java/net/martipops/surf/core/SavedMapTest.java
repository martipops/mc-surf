package net.martipops.surf.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.function.UnaryOperator;
import java.util.zip.GZIPOutputStream;
import net.martipops.surf.core.gen.Palette;
import org.junit.jupiter.api.Test;

/** Saved maps (format 2): exact revisions, the allowlist and caps, and the same bytes for the same content. */
class SavedMapTest {
    private static final String ID = "3f1c9b0e-1234-4abc-9def-0123456789ab";
    private static final SurfMap.Made MADE = new SurfMap.Made("1.4.0", Physics.MOVEMENT, "2026-12-15T10:00:00Z", "");
    private static final String GRAPH = "{\"nodes\": [{\"id\": 1, \"at\": [0, 4, 0]}, {\"id\": 2, \"at\": [20, 0, 0]}], \"links\": [[1, 2]]}";

    /** A small saved map: a floor, a ramp textured with a palette block, a start, a checkpoint, a push and a teleport. */
    private static SurfMap sample() {
        List<Brush> brushes = List.of(
            Brush.box(0, 0, 0x336699, -4, -1, -4, 4, 0, 4),
            Shapes.surfRamp(6, -10, -3, 40, 0, 3, true, 0x5b8fd9).withMaterial(Palette.material(Palette.DEFAULT_BLOCK)));
        List<Zone> zones = List.of(
            new Zone(0, -4, 0, -4, 4, 4, 4, 0, 0, 0, -90, Zone.Kind.START, 0, List.of(), Zone.Filter.ANY, Zone.MAIN),
            new Zone(0, 20, -6, -3, 22, 0, 3, 21, -5, 0, -90, Zone.Kind.CHECKPOINT, 1, List.of(), Zone.Filter.ANY, Zone.MAIN),
            Zone.push(0, 30, -8, -3, 32, -4, 3, new V3(400, 0, 0), List.of(), Zone.Filter.ANY),
            new Zone(0, -50, -40, -50, 60, -30, 50, 0, 0, 0, -90, Zone.Kind.TELEPORT, 0, List.of(), Zone.Filter.STANDING, Zone.MAIN));
        SurfMap plain = new SurfMap("surf_minecart", "Steve", "Four ramps.", V3.ZERO, -90, brushes, zones,
            List.of(new SurfMap.Sign(new V3(1, 0, 1), -90, List.of("Hello"))));
        return plain.withSaved(new SurfMap.Saved(ID, 40, MADE, List.of(SurfMap.FROM_SHAPE, SurfMap.FROM_GRAPH), List.of("normal", "sw"), 2,
            "", net.martipops.surf.core.gen.Graph.decode(GRAPH).encode(), "", ""));
    }

    private static SurfMap copy(SurfMap m, List<Brush> brushes, List<Zone> zones) {
        return new SurfMap(m.name, m.author, m.description, m.spawn, m.spawnYaw, brushes, zones, m.signs)
            .withSaved(new SurfMap.Saved(m.saved.id(), m.saved.unitsPerBlock(), m.saved.made(), fromFor(brushes.size()), m.saved.styles(),
                m.saved.tier(), m.saved.physics(), m.saved.graph(), m.saved.thumbnail(), m.saved.showcase()));
    }

    private static List<String> fromFor(int n) {
        List<String> f = new ArrayList<>();
        for (int i = 0; i < n; i++) f.add(SurfMap.FROM_SHAPE);
        return f;
    }

    @Test
    void aSavedMapReadsBackToTheSameBytesAndRevision() {
        SurfMap m = sample();
        String text = m.encode();
        assertTrue(text.startsWith("{\n  \"format\": 2,"), text);
        SurfMap again = SurfMap.parse(text);
        assertEquals(text, again.encode(), "a re-save of unchanged content is byte-identical");
        assertEquals(m.revision(), again.revision());
        assertTrue(again.revisionMatches());
        assertEquals(ID, again.saved.id());
        assertEquals(MADE, again.saved.made(), "made.at is kept, not stamped again");
        assertEquals(List.of("normal", "sw"), again.saved.styles());
        assertEquals(List.of(SurfMap.FROM_SHAPE, SurfMap.FROM_GRAPH), again.saved.brushFrom());
        assertTrue(text.contains("\"block\": \"" + Palette.DEFAULT_BLOCK + "\""), "the palette block is kept");
        assertTrue(again.brushes.get(1).textured(), "and read back as the ramp's material");
        assertEquals(64, again.revision().length());
        assertEquals(12, MapRevision.shortKey(again.revision()).length());
    }

    @Test
    void looksDontChangeTheRevision() {
        SurfMap m = sample();
        String r = m.revision();
        SurfMap looks = new SurfMap("renamed", "Alex", "Other words.", m.spawn, m.spawnYaw, recoloured(m.brushes), m.zones, List.of())
            .withSaved(new SurfMap.Saved(ID, 40, new SurfMap.Made("2.0", 9, "later", "abc"), m.saved.brushFrom(), List.of(), 0, "",
                "", Base64.getEncoder().encodeToString(new byte[] {1, 2, 3}), ""));
        assertEquals(r, looks.revision(), "names, colours, signs, the graph and the thumbnail are looks");
    }

    private static List<Brush> recoloured(List<Brush> bs) {
        List<Brush> out = new ArrayList<>();
        for (Brush b : bs) out.add(Brush.fromPlanes(0, 0, 0x112233, b.sides).withSolid(b.solid));
        return out;
    }

    @Test
    void everyPlayableFieldChangesTheRevision() {
        SurfMap m = sample();
        String r = m.revision();
        List<UnaryOperator<Zone>> zoneEdits = List.of(
            z -> new Zone(0, z.minX(), z.minY(), z.minZ(), z.maxX() + 1e-9, z.maxY(), z.maxZ(), z.destX(), z.destY(), z.destZ(), z.yaw(), z.kind(), z.index(), z.shapes(), z.filter(), z.track()),
            z -> new Zone(0, z.minX(), z.minY(), z.minZ(), z.maxX(), z.maxY(), z.maxZ(), z.destX(), z.destY() + 1e-9, z.destZ(), z.yaw(), z.kind(), z.index(), z.shapes(), z.filter(), z.track()),
            z -> new Zone(0, z.minX(), z.minY(), z.minZ(), z.maxX(), z.maxY(), z.maxZ(), z.destX(), z.destY(), z.destZ(), z.yaw() + 1, z.kind(), z.index(), z.shapes(), z.filter(), z.track()),
            z -> new Zone(0, z.minX(), z.minY(), z.minZ(), z.maxX(), z.maxY(), z.maxZ(), z.destX(), z.destY(), z.destZ(), z.yaw(), z.kind(), z.index(), z.shapes(), z.filter(), 1),
            z -> new Zone(0, z.minX(), z.minY(), z.minZ(), z.maxX(), z.maxY(), z.maxZ(), z.destX(), z.destY(), z.destZ(), z.yaw(), Zone.Kind.END, z.index(), z.shapes(), z.filter(), z.track()));
        for (int k = 0; k < zoneEdits.size(); k++) {
            List<Zone> zs = new ArrayList<>(m.zones);
            zs.set(0, zoneEdits.get(k).apply(zs.get(0)));
            assertNotEquals(r, copy(m, m.brushes, zs).revision(), "zone edit " + k);
        }
        // The teleport's filter: standing to unconditional.
        List<Zone> zs = new ArrayList<>(m.zones);
        Zone t = zs.get(3);
        zs.set(3, new Zone(0, t.minX(), t.minY(), t.minZ(), t.maxX(), t.maxY(), t.maxZ(), t.destX(), t.destY(), t.destZ(), t.yaw(), t.kind(), t.index(), t.shapes(), Zone.Filter.ANY, t.track()));
        assertNotEquals(r, copy(m, m.brushes, zs).revision(), "the filter");
        // The push's velocity.
        zs = new ArrayList<>(m.zones);
        Zone p = zs.get(2);
        zs.set(2, Zone.push(0, p.minX(), p.minY(), p.minZ(), p.maxX(), p.maxY(), p.maxZ(), new V3(401, 0, 0), List.of(), Zone.Filter.ANY));
        assertNotEquals(r, copy(m, m.brushes, zs).revision(), "the push");
        // A plane moved by 0.03 u at 40 u per block (under the tracer's 0.03125 u separation).
        List<Brush> bs = new ArrayList<>(m.brushes);
        double[] sides = bs.get(0).sides.clone();
        sides[3] += 0.03 / 40;
        bs.set(0, Brush.fromPlanes(0, 0, 0x336699, sides));
        assertNotEquals(r, copy(m, bs, m.zones).revision(), "a plane moved 0.03 u");
        bs = new ArrayList<>(m.brushes);
        bs.set(0, bs.get(0).withSolid(false));
        assertNotEquals(r, copy(m, bs, m.zones).revision(), "solidity");
        SurfMap scaled = sample().withSaved(new SurfMap.Saved(ID, 64, MADE, m.saved.brushFrom(), List.of(), 0, "", "", "", ""));
        assertNotEquals(r, scaled.revision(), "the map's own scale");
        SurfMap turned = new SurfMap(m.name, m.author, m.description, m.spawn, 0, m.brushes, m.zones, m.signs).withSaved(m.saved);
        assertNotEquals(r, turned.revision(), "the spawn's yaw");
    }

    @Test
    void orderCountsButDuplicatesAndNegativeZeroDont() {
        SurfMap m = sample();
        List<Brush> swapped = List.of(m.brushes.get(1), m.brushes.get(0));
        assertNotEquals(m.revision(), copy(m, swapped, m.zones).revision(), "two different brushes swapped");
        Brush b = m.brushes.get(0);
        SurfMap twice = copy(m, List.of(b, b), m.zones), twiceSwapped = copy(m, List.of(b, Brush.fromPlanes(0, 0, 0x336699, b.sides)), m.zones);
        assertEquals(twice.revision(), twiceSwapped.revision(), "two identical duplicates swapped");
        assertNotEquals(copy(m, List.of(b), m.zones).revision(), twice.revision(), "a duplicate is still a brush");
        double[] neg = b.sides.clone();
        for (int i = 0; i < neg.length; i++) if (neg[i] == 0) neg[i] = -0.0;
        assertEquals(copy(m, List.of(b), m.zones).revision(), copy(m, List.of(Brush.fromPlanes(0, 0, 0, neg)), m.zones).revision(), "-0 is 0");
    }

    @Test
    void aFileWhoseRevisionDoesntMatchIsNoticed() {
        String text = sample().encode();
        String r = sample().revision();
        SurfMap edited = SurfMap.parse(text.replace(r, "0".repeat(64)));
        assertFalse(edited.revisionMatches());
        assertEquals(r, edited.revision(), "it plays under the computed revision");
    }

    @Test
    void savedMapsAreStrict() {
        String good = sample().encode();
        refused(good.replace("\"tier\": 2,", "\"tier\": 2, \"secret\": 1,"), "secret: not a field");
        refused(good.replace("{\"planes\"", "{\"box\": [0,0,0,1,1,1], \"planes\""), "box: not a field");
        refused(good.replace("\"from\": \"shape\"", "\"from\": \"bsp\""), "from");
        refused(good.replace(Palette.DEFAULT_BLOCK, "brick/brickwall001a"), "a palette block");
        refused(good.replace("\"id\": \"" + ID, "\"id\": \"not-a-uuid"), "id");
        refused(good.replace("\"tier\": 2", "\"tier\": 99"), "tier");
        refused(good.replace("\"sw\"", "\"sideways-ish\""), "styles");
        refused(good.replace("\"revisionVersion\": 1", "\"revisionVersion\": 2"), "revisionVersion");
        refused(good.replace("\"unitsPerBlock\": 40", "\"unitsPerBlock\": 0.5"), "unitsPerBlock");
        refused(good.replace("\"physics\"", "\"x\"").replace("\"tier\": 2,", "\"tier\": 2, \"physics\": \"Surf Mode!\","), "physics");
        refused(good.replace("\"made\": {\"mod\"", "\"made\": {\"who\": \"me\", \"mod\""), "made.who");
        // A plane whose normal isn't of unit length.
        refused(good.replaceFirst("\\[1, 0, 0,", "[2, 0, 0,"), "unit length");
        assertThrows(IllegalArgumentException.class, () -> SurfMap.parse("{\"format\": 3, \"spawn\": {\"at\": [0,0,0]}}"));
    }

    @Test
    void capsHold() {
        SurfMap m = sample();
        // Spread over more than 30,000 blocks.
        List<Brush> far = new ArrayList<>(m.brushes);
        far.add(Brush.box(0, 0, 0, 30_001, 0, 0, 30_002, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> SurfMap.parse(copy(m, far, m.zones).encode()), "span");
        String name = "x".repeat(SurfMap.MAX_NAME + 1);
        refused(m.encode().replace("\"surf_minecart\"", "\"" + name + "\""), "name");
        // The writer holds the same caps: a map it couldn't read back is refused before a file is written.
        assertThrows(IllegalArgumentException.class, () -> new SurfMap(name, "", "", V3.ZERO, 0, List.of(), List.of(), List.of())
            .withSaved(new SurfMap.Saved(ID, 40, MADE, List.of(), List.of(), 0, "", "", "", "")), "a name over the cap");
    }

    @Test
    void attachmentCapsCountDecodedBytes() {
        // Both caps are 3k + 1 bytes, so max, max + 1 and max + 2 encode to the same length: only decoding tells.
        attachmentCap("thumbnail", SurfMap.MAX_THUMBNAIL_BYTES, true);
        attachmentCap("showcase", SurfMap.MAX_SHOWCASE_BYTES, false);
    }

    private static void attachmentCap(String key, int max, boolean thumbnail) {
        SurfMap m = sample();
        for (int extra = 0; extra <= 2; extra++) {
            String data = Base64.getEncoder().encodeToString(new byte[max + extra]);
            assertEquals(Base64.getEncoder().encodeToString(new byte[max]).length(), data.length(), key + " +" + extra + " encodes alike");
            SurfMap.Saved s = new SurfMap.Saved(ID, 40, MADE, m.saved.brushFrom(), List.of(), 0, "", "", thumbnail ? data : "", thumbnail ? "" : data);
            if (extra == 0) {
                assertEquals(data, (thumbnail ? sample().withSaved(s).saved.thumbnail() : sample().withSaved(s).saved.showcase()), key + " at the cap");
            } else {
                IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> sample().withSaved(s), key + " +" + extra);
                assertTrue(e.getMessage().contains(key), e.getMessage());
            }
        }
        // And as a file: the cap's own bytes, with two more put in.
        String at = Base64.getEncoder().encodeToString(new byte[max]), over = Base64.getEncoder().encodeToString(new byte[max + 2]);
        SurfMap.Saved s = new SurfMap.Saved(ID, 40, MADE, m.saved.brushFrom(), List.of(), 0, "", "", thumbnail ? at : "", thumbnail ? "" : at);
        refused(sample().withSaved(s).encode().replace(at, over), key);
    }

    @Test
    void theOldLoadPathsRefuseSavedMaps() {
        // A saved map at another scale, under a name a format 1 map had: refused where only format 1 may load.
        SurfMap m = sample();
        SurfMap scaled = sample().withSaved(new SurfMap.Saved(ID, 64, MADE, m.saved.brushFrom(), List.of(), 0, "", "", "", ""));
        for (SurfMap saved : List.of(m, scaled)) {
            IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> SurfMap.parseLegacy(saved.encode()));
            assertEquals(SurfMap.SAVED_NOT_LOADABLE, e.getMessage());
        }
        // A format 1 map of the same name still loads, as it always has: scale 1, blocks as they are.
        SurfMap plain = new SurfMap("surf_minecart", "Steve", "", V3.ZERO, -90, List.of(Brush.box(0, 0, 0, 0, 0, 0, 2, 1, 2)), List.of(), List.of());
        SurfMap legacy = SurfMap.parseLegacy(plain.encode());
        assertEquals(plain.encode(), legacy.encode());
        assertEquals(2, legacy.place(V3.ZERO, 1).brushes().get(0).maxX, 1e-9);
    }

    @Test
    void triggerShapesAreKept() {
        SurfMap m = sample();
        double[] half = {1, 0, 0, 1, -1, 0, 0, 0, 0, 1, 0, 1, 0, -1, 0, 0, 0, 0, 1, 0.5, 0, 0, -1, 0};
        List<Zone> zs = new ArrayList<>(m.zones);
        zs.add(new Zone(0, 0, 0, 0, 1, 1, 1, 0, 2, 0, 0, Zone.Kind.END, 0, List.of(half), Zone.Filter.ANY, Zone.MAIN));
        SurfMap shaped = copy(m, m.brushes, zs);
        String text = shaped.encode();
        assertTrue(text.contains("\"shapes\""), text);
        SurfMap back = SurfMap.parse(text);
        assertEquals(text, back.encode(), "byte-identical");
        assertTrue(back.revisionMatches(), "its own stated revision matches");
        assertEquals(List.of(half.length), back.zones.get(4).shapes().stream().map(s -> s.length).toList());
        zs.set(4, new Zone(0, 0, 0, 0, 1, 1, 1, 0, 2, 0, 0, Zone.Kind.END, 0, List.of(), Zone.Filter.ANY, Zone.MAIN));
        assertNotEquals(shaped.revision(), copy(m, m.brushes, zs).revision(), "a shape isn't its box");
        refused(text.replace("\"shapes\": [[1,", "\"shapes\": [[1, 0,"), "planes of 4 numbers");
        refused(text.replace("\"shapes\": [[", "\"shapes\": [], \"x\": [["), "x: not a field");
    }

    @Test
    void zonesCarryOnlyWhatTheirKindUses() {
        String good = sample().encode();
        refused(good.replace("\"push\": [400, 0, 0]}", "\"push\": [400, 0, 0], \"yaw\": 0}"), "yaw: not a field of a push zone");
        refused(good.replace("\"push\": [400, 0, 0]}", "\"push\": [400, 0, 0], \"track\": 1}"), "track: not a field of a push zone");
        refused(good.replace("{\"kind\": \"start\",", "{\"kind\": \"start\", \"push\": [1, 0, 0],"), "only a push zone's");
        refused(good.replace("\"filter\": \"standing\"", "\"filter\": \"sometimes\""), "filter");
    }

    @Test
    void numbersAreWhatTheyClaim() {
        String good = sample().encode();
        refused(good.replace("\"tier\": 2", "\"tier\": 2.5"), "tier: a whole number");
        refused(good.replace("\"index\": 1", "\"index\": 1.5"), "index: a whole number");
        refused(good.replace("\"format\": 2", "\"format\": 1.5"), "format: a whole number");
        refused(good.replaceFirst("\"yaw\": -90\\}", "\"yaw\": 1e39}"), "spawn.yaw");
        // A yaw past a float's range is refused in format 1 too: as a float it would be written as Infinity.
        assertThrows(IllegalArgumentException.class, () -> SurfMap.parse("{\"format\": 1, \"spawn\": {\"at\": [0, 0, 0], \"yaw\": 1e39}}"));
    }

    @Test
    void theGraphIsCheckedLikeTheRest() {
        String good = sample().encode();
        refused(good.replace("\"id\":1,", "\"id\":1,\"secret\":2,"), "graph: not as the generator writes it");
        // A graph point far from everything else: within the span or refused, file and writer alike.
        refused(good.replace("\"at\":[20,0,0]", "\"at\":[30001,0,0]"), "spans more than");
        SurfMap m = sample();
        String far = net.martipops.surf.core.gen.Graph.decode(GRAPH.replace("[20, 0, 0]", "[30001, 0, 0]")).encode();
        assertThrows(IllegalArgumentException.class, () -> sample().withSaved(new SurfMap.Saved(ID, 40, MADE, m.saved.brushFrom(),
            List.of(), 0, "", far, "", "")));
    }

    @Test
    void aKeyTwiceRefusesASavedMapOnly() {
        refused(sample().encode().replace("\"tier\": 2,", "\"tier\": 2, \"tier\": 3,"), "twice");
        // Format 1 reads as it always has: the last one counts.
        assertEquals("b", SurfMap.parse("{\"format\": 1, \"name\": \"a\", \"name\": \"b\", \"spawn\": {\"at\": [0, 0, 0]}}").name);
        // Nesting has a bound, for any file.
        assertThrows(IllegalArgumentException.class, () -> Json.parse("[".repeat(Json.MAX_DEPTH + 1) + "]".repeat(Json.MAX_DEPTH + 1)));
        assertTrue(Json.parse("[".repeat(Json.MAX_DEPTH) + "]".repeat(Json.MAX_DEPTH)) instanceof List, "at the bound it reads");
    }

    @Test
    void gzipReadsAndBombsStop() throws Exception {
        byte[] text = sample().encode().getBytes(StandardCharsets.UTF_8);
        assertEquals(sample().revision(), SurfMap.read(gzip(text)).revision());
        assertEquals(sample().revision(), SurfMap.read(text).revision());
        byte[] bomb = gzip(new byte[SurfMap.MAX_EXPANDED_BYTES + 1]);
        assertTrue(bomb.length < SurfMap.MAX_STORED_BYTES);
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> SurfMap.read(bomb));
        assertTrue(e.getMessage().contains("expanded"), e.getMessage());
        e = assertThrows(IllegalArgumentException.class, () -> SurfMap.read(new byte[SurfMap.MAX_STORED_BYTES + 1]));
        assertTrue(e.getMessage().contains("stored"), e.getMessage());
    }

    @Test
    void importedMaterialsAreNeverWritten() {
        Brush imported = Brush.box(0, 0, 0, 0, 0, 0, 1, 1, 1).withMaterial("brick/brickwall001a");
        SurfMap m = sample();
        String text = copy(m, List.of(imported), m.zones).encode();
        assertFalse(text.contains("brick"), "a map's material name never goes into a saved file");
        assertFalse(SurfMap.parse(text).brushes.get(0).textured(), "it reads back colour only");
    }

    private static void refused(String text, String says) {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> SurfMap.parse(text), says);
        assertTrue(e.getMessage().contains(says), "wanted \"" + says + "\" in: " + e.getMessage());
    }

    private static byte[] gzip(byte[] b) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (GZIPOutputStream z = new GZIPOutputStream(out)) {
            z.write(b);
        }
        return out.toByteArray();
    }
}
