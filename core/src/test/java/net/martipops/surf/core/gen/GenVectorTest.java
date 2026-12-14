package net.martipops.surf.core.gen;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;
import net.martipops.surf.core.Brush;
import net.martipops.surf.core.Json;
import net.martipops.surf.core.V3;
import org.junit.jupiter.api.Test;

/**
 * Generator test vectors: language-neutral files a port of the generator replays (the standalone editor's Rust
 * port first, docs/porting.md). Each case in testdata/gen/cases is a graph; its vector, testdata/gen/[name].json,
 * holds every link's brushes as made here (planes and corners). This test writes each case's vector to
 * core/build/gen-vectors and holds the generator to the committed ones: a change to the generator that moves a
 * brush fails here until the vectors are made again on purpose (copy the new files over, say why in the commit).
 */
class GenVectorTest {
    private static final Path CASES = Path.of("..", "testdata", "gen", "cases");
    private static final Path VECTORS = Path.of("..", "testdata", "gen");
    private static final Path OUT = Path.of("build", "gen-vectors");
    /** How far a port's planes and corners may be from these (blocks; also unit-normal components). */
    static final double TOLERANCE = 1e-6;

    @Test
    void everyCaseMatchesItsVector() throws Exception {
        List<Path> cases;
        try (Stream<Path> s = Files.list(CASES)) {
            cases = s.filter(p -> p.toString().endsWith(".graph.json")).sorted().toList();
        }
        assertFalse(cases.isEmpty(), "cases in " + CASES.toAbsolutePath());
        Files.createDirectories(OUT);
        List<String> problems = new ArrayList<>();
        for (Path c : cases) {
            String name = c.getFileName().toString().replace(".graph.json", "");
            Graph g = Graph.decode(Files.readString(c));
            String vector = write(name, g);
            Files.writeString(OUT.resolve(name + ".json"), vector);
            Path committed = VECTORS.resolve(name + ".json");
            if (!Files.exists(committed)) {
                problems.add(name + ": no vector yet; check core/build/gen-vectors/" + name + ".json and copy it to testdata/gen/");
                continue;
            }
            String diff = compare(Json.parse(Files.readString(committed)), Json.parse(vector));
            if (diff != null) problems.add(name + ": " + diff);
        }
        assertTrue(problems.isEmpty(), String.join("\n", problems));
    }

    /** The vector for one graph: the graph itself, and per link (in the graph's order) its brushes. */
    static String write(String name, Graph g) {
        StringBuilder b = new StringBuilder();
        b.append("{\"name\": \"").append(name).append("\",\n");
        b.append(" \"source\": \"mc-surf core gen/Generator, written by GenVectorTest\",\n");
        b.append(" \"units\": \"Minecraft blocks and axes (y up); a brush is solid where n.p <= d for every plane [nx, ny, nz, d]\",\n");
        b.append(" \"tolerance\": ").append(TOLERANCE).append(",\n");
        b.append(" \"graph\": ").append(g.encode().strip()).append(",\n");
        b.append(" \"links\": [");
        boolean firstLink = true;
        for (Map.Entry<Graph.Link, List<Brush>> e : g.generate().entrySet()) {
            b.append(firstLink ? "\n" : ",\n").append("  {\"from\": ").append(e.getKey().from()).append(", \"to\": ").append(e.getKey().to())
                .append(", \"brushes\": [");
            firstLink = false;
            boolean firstBrush = true;
            for (Brush r : e.getValue()) {
                b.append(firstBrush ? "\n" : ",\n").append("   {\"color\": \"").append(String.format(Locale.ROOT, "#%06x", r.color)).append('"');
                firstBrush = false;
                Brush.SideTexture t = r.sideTexture(0);
                if (t != null) b.append(", \"material\": \"").append(t.material()).append('"');
                b.append(", \"planes\": [");
                for (int i = 0; i < r.sides.length; i += 4) {
                    b.append(i == 0 ? "" : ", ").append('[').append(r.sides[i]).append(", ").append(r.sides[i + 1]).append(", ")
                        .append(r.sides[i + 2]).append(", ").append(r.sides[i + 3]).append(']');
                }
                b.append("], \"vertices\": [");
                boolean firstVertex = true;
                for (V3 v : r.vertices()) {
                    b.append(firstVertex ? "" : ", ").append('[').append(v.x).append(", ").append(v.y).append(", ").append(v.z).append(']');
                    firstVertex = false;
                }
                b.append("]}");
            }
            b.append(e.getValue().isEmpty() ? "]}" : "\n  ]}");
        }
        return b.append("\n ]}\n").toString();
    }

    /** Null if the two vectors make the same brushes (planes and corners as sets, within TOLERANCE), else the first difference. */
    @SuppressWarnings("unchecked")
    static String compare(Object expected, Object got) {
        List<Object> el = (List<Object>) ((Map<String, Object>) expected).get("links"), gl = (List<Object>) ((Map<String, Object>) got).get("links");
        if (el.size() != gl.size()) return "links: " + el.size() + " expected, " + gl.size() + " made";
        for (int i = 0; i < el.size(); i++) {
            Map<String, Object> e = (Map<String, Object>) el.get(i), g = (Map<String, Object>) gl.get(i);
            String link = "link " + num(e.get("from")) + "-" + num(e.get("to"));
            if (!e.get("from").equals(g.get("from")) || !e.get("to").equals(g.get("to"))) return link + ": made " + num(g.get("from")) + "-" + num(g.get("to"));
            List<Object> eb = (List<Object>) e.get("brushes"), gb = (List<Object>) g.get("brushes");
            if (eb.size() != gb.size()) return link + ": " + eb.size() + " brushes expected, " + gb.size() + " made";
            for (int j = 0; j < eb.size(); j++) {
                Map<String, Object> x = (Map<String, Object>) eb.get(j), y = (Map<String, Object>) gb.get(j);
                String where = link + " brush " + j;
                if (!x.get("color").equals(y.get("color")) || !String.valueOf(x.get("material")).equals(String.valueOf(y.get("material")))) {
                    return where + ": colour or material";
                }
                if (!sameSet((List<Object>) x.get("planes"), (List<Object>) y.get("planes"))) return where + ": planes differ";
                if (!sameSet((List<Object>) x.get("vertices"), (List<Object>) y.get("vertices"))) return where + ": corners differ";
            }
        }
        return null;
    }

    private static String num(Object o) {
        return Long.toString(((Double) o).longValue());
    }

    /** Each list of number tuples matches the other one for one, within TOLERANCE, in any order. */
    @SuppressWarnings("unchecked")
    private static boolean sameSet(List<Object> a, List<Object> b) {
        if (a.size() != b.size()) return false;
        boolean[] used = new boolean[b.size()];
        outer:
        for (Object x : a) {
            List<Object> p = (List<Object>) x;
            for (int k = 0; k < b.size(); k++) {
                if (used[k]) continue;
                List<Object> q = (List<Object>) b.get(k);
                boolean same = p.size() == q.size();
                for (int c = 0; same && c < p.size(); c++) same = Math.abs((Double) p.get(c) - (Double) q.get(c)) <= TOLERANCE;
                if (same) {
                    used[k] = true;
                    continue outer;
                }
            }
            return false;
        }
        return true;
    }
}
