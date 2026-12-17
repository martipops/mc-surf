package net.martipops.surf.core.gen;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import net.martipops.surf.core.Brush;
import net.martipops.surf.core.Json;
import net.martipops.surf.core.V3;

/**
 * The generator graph: nodes, and links from one node to another along which ramps form (Generator). Engine-free:
 * the survival generator blocks, creative commands and a standalone editor are front ends to it. Saved as JSON
 * (encode, decode). Not thread-safe.
 */
public final class Graph {
    /** A ramp from one node to another. */
    public record Link(long from, long to) {}

    /**
     * How a link's ramp runs (docs/builder-plan.md D4): its curve (LINE straight, ARC a circular arc bulging by
     * bend times the distance, positive to the right going along, SPLINE smooth through the neighbours), and its
     * pieces (0: about one a block for curves). A link without its own segment takes its first node's kind,
     * curvature and segments, as every link did before segments existed.
     */
    public record Segment(Node.Kind curve, double bend, int pieces) {
        public Segment {
            if (curve == null) throw new IllegalArgumentException("a segment needs a curve");
            if (!Node.validBend(bend)) throw new IllegalArgumentException("bend " + bend + ": -0.5 to 0.5, or auto");
            if (pieces < 0 || pieces > Node.MAX_SEGMENTS) throw new IllegalArgumentException("pieces " + pieces + ": 0 to " + Node.MAX_SEGMENTS);
        }

        /** What a link without its own segment takes from its first node. */
        public static Segment of(Node from) {
            return new Segment(from.kind(), from.curvature(), from.segments());
        }
    }

    /**
     * The file format written when no link has its own segment and every point is a plain corner (so older builds
     * still read it), with segments, with joints, and with profiles (pipes): older builds refuse a newer format rather
     * than drop what it has.
     */
    public static final int FORMAT = 1, FORMAT_SEGMENTS = 2, FORMAT_JOINTS = 3, FORMAT_PROFILES = 4;
    /** Some point has a drawn section (Section; surf-editor docs/drawn-sections.md). */
    public static final int FORMAT_SECTIONS = 5;
    /**
     * Some point is a 3-point arc (Node.Kind.ARC3), or some curvature or bend is "auto" (Node.AUTO). The newest this
     * reads. A graph without them is written as before, so files and saved maps keep their exact form.
     */
    public static final int FORMAT_ARCS = 6;
    /** How an AUTO curvature or bend is written. */
    static final String AUTO_JSON = "auto";
    public static final int MAX_NODES = 4096, MAX_LINKS = 8192;

    private final Map<Long, Node> nodes = new LinkedHashMap<>();
    private final List<Link> links = new ArrayList<>();
    /** Links with their own segment (the rest follow their first node). */
    private final Map<Link, Segment> segments = new LinkedHashMap<>();
    private long nextId = 1;

    public Collection<Node> nodes() {
        return java.util.Collections.unmodifiableCollection(nodes.values());
    }

    public List<Link> links() {
        return java.util.Collections.unmodifiableList(links);
    }

    public Node node(long id) {
        return nodes.get(id);
    }

    /** A fresh node id. */
    public long newId() {
        return nextId++;
    }

    /** Adds a node, or replaces the one with its id (moved, retuned). */
    public void put(Node n) {
        if (!nodes.containsKey(n.id()) && nodes.size() >= MAX_NODES) throw new IllegalStateException("at most " + MAX_NODES + " nodes");
        nodes.put(n.id(), n);
        nextId = Math.max(nextId, n.id() + 1);
    }

    /** Removes a node and its links; false if there was none. */
    public boolean remove(long id) {
        if (nodes.remove(id) == null) return false;
        links.removeIf(l -> l.from == id || l.to == id);
        segments.keySet().removeIf(l -> l.from == id || l.to == id);
        return true;
    }

    /** How a link's ramp runs: its own segment, or its first node's kind, curvature and segments. */
    public Segment segment(Link l) {
        Segment s = segments.get(l);
        return s != null ? s : Segment.of(nodes.get(l.from));
    }

    /** The segment of the link from one node to the other (that way round). */
    public Segment segment(long from, long to) {
        return segment(new Link(from, to));
    }

    /** Whether a link has its own segment rather than following its first node. */
    public boolean ownSegment(Link l) {
        return segments.containsKey(l);
    }

    /** Gives a link its own segment, or (null) makes it follow its first node again. */
    public void setSegment(Link l, Segment s) {
        if (!links.contains(l)) throw new IllegalArgumentException("no link from " + l.from + " to " + l.to);
        if (s == null) segments.remove(l);
        else segments.put(l, s);
    }

    /** Links two nodes (a ramp from one to the other). A link already there, or the same one reversed, isn't added again. */
    public boolean link(long from, long to) {
        if (from == to) throw new IllegalArgumentException("a node can't link to itself");
        if (!nodes.containsKey(from) || !nodes.containsKey(to)) throw new IllegalArgumentException("no node " + (nodes.containsKey(from) ? to : from));
        if (linked(from, to)) return false;
        if (links.size() >= MAX_LINKS) throw new IllegalStateException("at most " + MAX_LINKS + " links");
        links.add(new Link(from, to));
        return true;
    }

    public boolean unlink(long a, long b) {
        segments.keySet().removeIf(l -> l.from == a && l.to == b || l.from == b && l.to == a);
        return links.removeIf(l -> l.from == a && l.to == b || l.from == b && l.to == a);
    }

    public boolean linked(long a, long b) {
        for (Link l : links) if (l.from == a && l.to == b || l.from == b && l.to == a) return true;
        return false;
    }

    /** The links into a node, and out of it. */
    public List<Link> into(long id) {
        return links.stream().filter(l -> l.to == id).toList();
    }

    public List<Link> outOf(long id) {
        return links.stream().filter(l -> l.from == id).toList();
    }

    /**
     * The links whose ramps change when this node changes: its own, and the ones next to them (their ends bend with
     * it: a spline's tangents and a 3-point arc's circle come from the neighbours). An arc turning AUTO takes its
     * direction from the ramp next to it, so a run of them changes along with it. And every ramp meeting one of
     * those at a point: its mitre or smooth joint there follows their direction.
     */
    public Set<Link> touching(long id) {
        Set<Long> near = new HashSet<>();
        near.add(id);
        for (Link l : links) {
            if (l.from == id) near.add(l.to);
            if (l.to == id) near.add(l.from);
        }
        Set<Link> out = new java.util.LinkedHashSet<>();
        for (Link l : links) if (near.contains(l.from) || near.contains(l.to)) out.add(l);
        // Auto arcs next to a changed ramp change too, and then those next to them: until none is added.
        Set<Long> reached = new HashSet<>();
        for (Link l : out) {
            reached.add(l.from);
            reached.add(l.to);
        }
        boolean grew = true;
        while (grew) {
            grew = false;
            for (Link l : links) {
                if (out.contains(l) || !autoArc(l) || !reached.contains(l.from) && !reached.contains(l.to)) continue;
                out.add(l);
                reached.add(l.from);
                reached.add(l.to);
                grew = true;
            }
        }
        // The joints at the ends of every ramp whose curve may have changed.
        for (Link l : links) if (reached.contains(l.from) || reached.contains(l.to)) out.add(l);
        return out;
    }

    /** Whether a link is an arc turning AUTO (its own segment's, or its first node's). */
    private boolean autoArc(Link l) {
        Segment s = segment(l);
        return s.curve() == Node.Kind.ARC && Node.auto(s.bend());
    }

    /** Every link's ramp. */
    public Map<Link, List<Brush>> generate() {
        Map<Link, List<Brush>> out = new LinkedHashMap<>();
        for (Link l : links) out.put(l, Generator.ramp(this, l));
        return out;
    }

    // --- saving ---

    public String encode() {
        // Only a graph with segments needs the newer format (older builds refuse it rather than drop the curves).
        // So do joints other than a corner.
        boolean joints = nodes.values().stream().anyMatch(n -> !n.joint().equals(Node.Joint.CORNER));
        boolean profiles = nodes.values().stream().anyMatch(n -> !n.profile().equals(Profile.RAMP));
        boolean drawn = nodes.values().stream().anyMatch(n -> n.profile().type() == Profile.Type.DRAWN);
        boolean arcs = nodes.values().stream().anyMatch(n -> n.kind() == Node.Kind.ARC3 || Node.auto(n.curvature()))
            || segments.values().stream().anyMatch(s -> s.curve() == Node.Kind.ARC3 || Node.auto(s.bend()));
        int format = arcs ? FORMAT_ARCS : drawn ? FORMAT_SECTIONS : profiles ? FORMAT_PROFILES : joints ? FORMAT_JOINTS
            : segments.isEmpty() ? FORMAT : FORMAT_SEGMENTS;
        StringBuilder b = new StringBuilder("{\"format\": ").append(format).append(", \"nodes\": [");
        boolean first = true;
        for (Node n : nodes.values()) {
            b.append(first ? "\n" : ",\n").append("  {\"id\": ").append(n.id()).append(", \"at\": [").append(num(n.at().x)).append(", ")
                .append(num(n.at().y)).append(", ").append(num(n.at().z)).append("], \"kind\": \"").append(n.kind().name().toLowerCase(Locale.ROOT))
                .append("\", \"width\": ").append(num(n.width())).append(", \"height\": ").append(num(n.height()))
                .append(", \"curvature\": ").append(bendJson(n.curvature())).append(", \"segments\": ").append(n.segments())
                .append(", \"sides\": \"").append(n.sides().name().toLowerCase(Locale.ROOT)).append("\", \"color\": \"")
                .append(String.format(Locale.ROOT, "#%06x", n.color())).append('"')
                .append(n.texture().isEmpty() ? "" : ", \"texture\": \"" + n.texture() + "\"")
                .append(n.shape().isEmpty() ? "" : ", \"shape\": \"" + n.shape() + "\"")
                .append(n.bank() == 0 ? "" : ", \"bank\": " + num(n.bank()))
                .append(n.bias() == 0 ? "" : ", \"bias\": " + num(n.bias()))
                .append(n.joint().equals(Node.Joint.CORNER) ? "" : jointJson(n.joint()))
                .append(n.profile().equals(Profile.RAMP) ? "" : profileJson(n.profile())).append('}');
            first = false;
        }
        b.append(nodes.isEmpty() ? "" : "\n").append("], \"links\": [");
        for (int i = 0; i < links.size(); i++) {
            Link l = links.get(i);
            Segment s = segments.get(l);
            b.append(i == 0 ? "" : ", ");
            if (s == null) {
                b.append('[').append(l.from).append(", ").append(l.to).append(']');
            } else {
                b.append("{\"from\": ").append(l.from).append(", \"to\": ").append(l.to).append(", \"curve\": \"")
                    .append(s.curve().name().toLowerCase(Locale.ROOT)).append("\", \"bend\": ").append(bendJson(s.bend()))
                    .append(", \"pieces\": ").append(s.pieces()).append('}');
            }
        }
        return b.append("]}\n").toString();
    }

    private static String jointJson(Node.Joint j) {
        return ", \"joint\": {\"smooth\": " + j.smooth() + ", \"tension\": " + num(j.tension()) + ", \"through\": " + j.through()
            + ", \"cap\": \"" + j.cap().name().toLowerCase(Locale.ROOT) + "\"}";
    }

    private static String profileJson(Profile p) {
        return ", \"profile\": {\"type\": \"" + p.type().name().toLowerCase(Locale.ROOT) + "\", \"wall\": " + num(p.wall()) + ", \"panels\": "
            + p.panels() + ", \"slot\": " + num(p.slot()) + (p.section() == null ? "" : sectionJson(p.section())) + "}";
    }

    /** As surf-graph writes it: ", \"section\": {\"points\": [[x, y], ...], \"closed\": bool}". */
    private static String sectionJson(Section s) {
        StringBuilder b = new StringBuilder(", \"section\": {\"points\": [");
        for (int i = 0; i < s.points().size(); i++) {
            Section.Corner c = s.points().get(i);
            b.append(i == 0 ? "" : ", ").append('[').append(num(c.x())).append(", ").append(num(c.y())).append(']');
        }
        return b.append("], \"closed\": ").append(s.closed()).append('}').toString();
    }

    @SuppressWarnings("unchecked")
    private static Profile profile(Object o, String where) {
        if (o == null) return Profile.RAMP;
        if (!(o instanceof Map)) throw new IllegalArgumentException(where + ".profile: expected an object");
        Map<String, Object> p = (Map<String, Object>) o;
        Profile.Type type = Profile.Type.valueOf(str(p, "type", "ramp").toUpperCase(Locale.ROOT));
        // Any section is read, so a profile that isn't drawn but has one is refused (rule 5), not quietly dropped.
        Section section = p.containsKey("section") ? section(p.get("section")) : null;
        return new Profile(type, num(p, "wall", Profile.DEFAULT_WALL), (int) num(p, "panels", Profile.DEFAULT_PANELS), num(p, "slot", 0), section);
    }

    /** A drawn section: {"points": [[x, y], ...], "closed": bool} (its rules checked as it's made). */
    @SuppressWarnings("unchecked")
    private static Section section(Object o) {
        if (!(o instanceof Map)) throw new IllegalArgumentException("profile.section: expected an object");
        Map<String, Object> s = (Map<String, Object>) o;
        List<Object> pts = list(s.get("points"), "profile.section.points");
        Object closed = s.getOrDefault("closed", false);
        if (!(closed instanceof Boolean c)) throw new IllegalArgumentException("profile.section.closed: true or false");
        // Counted before any corner is read (a file with a huge list is refused at once).
        String count = Section.countProblem(pts.size(), c);
        if (count != null) throw new IllegalArgumentException(count);
        List<Section.Corner> corners = new ArrayList<>();
        for (int i = 0; i < pts.size(); i++) {
            String where = "profile.section.points[" + i + "]";
            List<Object> xy = list(pts.get(i), where);
            if (xy.size() != 2) throw new IllegalArgumentException(where + ": [x, y]");
            corners.add(new Section.Corner(d(xy.get(0), where), d(xy.get(1), where)));
        }
        return new Section(corners, c);
    }

    @SuppressWarnings("unchecked")
    private static Node.Joint joint(Object o, String where) {
        if (o == null) return Node.Joint.CORNER;
        if (!(o instanceof Map)) throw new IllegalArgumentException(where + ".joint: expected an object");
        Map<String, Object> j = (Map<String, Object>) o;
        Object smooth = j.getOrDefault("smooth", false);
        if (!(smooth instanceof Boolean s)) throw new IllegalArgumentException(where + ".joint.smooth: true or false");
        return new Node.Joint(s, num(j, "tension", 0), (long) num(j, "through", Node.Joint.AUTO),
            Node.Joint.Cap.valueOf(str(j, "cap", "flat").toUpperCase(Locale.ROOT)));
    }

    private static String num(double v) {
        return v == Math.rint(v) && Math.abs(v) < 1e15 ? Long.toString((long) v) : Double.toString(v);
    }

    /** A curvature or bend: its number, or "auto". */
    private static String bendJson(double v) {
        return Node.auto(v) ? "\"" + AUTO_JSON + "\"" : num(v);
    }

    /** A curvature or bend as written (bendJson): a number, or "auto". */
    private static double bend(Map<String, Object> m, String key, double fallback) {
        Object v = m.get(key);
        if (AUTO_JSON.equals(v)) return Node.AUTO;
        return num(m, key, fallback);
    }

    /** Reads a saved graph; a mistake throws IllegalArgumentException saying where. */
    @SuppressWarnings("unchecked")
    public static Graph decode(String json) {
        Object root = Json.parse(json);
        if (!(root instanceof Map)) throw new IllegalArgumentException("a graph is a JSON object");
        Map<String, Object> m = (Map<String, Object>) root;
        Object format = m.get("format");
        if (format instanceof Double f && f > FORMAT_ARCS) throw new IllegalArgumentException("format " + f.intValue() + " is newer than this mod reads");
        Graph g = new Graph();
        List<Object> ns = list(m.getOrDefault("nodes", List.of()), "nodes");
        for (int i = 0; i < ns.size(); i++) {
            String where = "nodes[" + i + "]";
            if (!(ns.get(i) instanceof Map)) throw new IllegalArgumentException(where + ": expected an object");
            Map<String, Object> n = (Map<String, Object>) ns.get(i);
            List<Object> at = list(n.get("at"), where + ".at");
            if (at.size() != 3) throw new IllegalArgumentException(where + ".at: [x, y, z]");
            try {
                g.put(new Node((long) num(n, "id", where), new V3(d(at.get(0), where), d(at.get(1), where), d(at.get(2), where)),
                    Node.Kind.valueOf(str(n, "kind", "line").toUpperCase(Locale.ROOT)), num(n, "width", Node.DEFAULT_WIDTH),
                    num(n, "height", Node.DEFAULT_HEIGHT), bend(n, "curvature", 0), (int) num(n, "segments", 0),
                    Node.Sides.valueOf(str(n, "sides", "both").toUpperCase(Locale.ROOT)), color(str(n, "color", "#5b8fd9"), where),
                    str(n, "texture", Palette.NONE), str(n, "shape", Node.NO_SHAPE), num(n, "bank", 0), num(n, "bias", 0),
                    joint(n.get("joint"), where), profile(n.get("profile"), where)));
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException(where + ": " + e.getMessage(), e);
            }
        }
        List<Object> ls = list(m.getOrDefault("links", List.of()), "links");
        for (int i = 0; i < ls.size(); i++) {
            String where = "links[" + i + "]";
            try {
                if (ls.get(i) instanceof Map) {
                    // A link with its own segment: {"from", "to", "curve", "bend", "pieces"}.
                    Map<String, Object> l = (Map<String, Object>) ls.get(i);
                    long from = (long) num(l, "from", where), to = (long) num(l, "to", where);
                    g.link(from, to);
                    g.setSegment(new Link(from, to), new Segment(Node.Kind.valueOf(str(l, "curve", "line").toUpperCase(Locale.ROOT)),
                        bend(l, "bend", 0), (int) num(l, "pieces", 0)));
                } else {
                    List<Object> l = list(ls.get(i), where);
                    if (l.size() != 2) throw new IllegalArgumentException("[from, to]");
                    g.link((long) d(l.get(0), where), (long) d(l.get(1), where));
                }
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException(where + ": " + e.getMessage(), e);
            }
        }
        return g;
    }

    @SuppressWarnings("unchecked")
    private static List<Object> list(Object o, String where) {
        if (!(o instanceof List)) throw new IllegalArgumentException(where + ": expected a list");
        return (List<Object>) o;
    }

    private static double d(Object o, String where) {
        if (!(o instanceof Double v) || !Double.isFinite(v)) throw new IllegalArgumentException(where + ": expected a number");
        return v;
    }

    private static double num(Map<String, Object> m, String key, double otherwise) {
        Object o = m.get(key);
        return o == null ? otherwise : d(o, key);
    }

    private static double num(Map<String, Object> m, String key, String where) {
        if (!m.containsKey(key)) throw new IllegalArgumentException(where + ": needs " + key);
        return d(m.get(key), where + "." + key);
    }

    private static String str(Map<String, Object> m, String key, String otherwise) {
        Object o = m.get(key);
        if (o == null) return otherwise;
        if (!(o instanceof String s)) throw new IllegalArgumentException(key + ": expected text");
        return s;
    }

    private static int color(String s, String where) {
        try {
            if (s.length() == 7 && s.startsWith("#")) return Integer.parseInt(s.substring(1), 16);
        } catch (NumberFormatException e) {
            // reported below
        }
        throw new IllegalArgumentException(where + ".color: \"#rrggbb\"");
    }
}
