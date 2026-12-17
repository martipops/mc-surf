package net.martipops.surf.core.gen;

import java.util.ArrayList;
import java.util.List;

/**
 * Editing a drawn section, as the section screen does: a preset to start from, corners snapped to a fraction of a
 * block, dragged, added on an edge or taken away (each with its mirror image across the middle, when mirroring), and
 * what each edge's inside face is to a surfer. An edit gives a new Section, or an IllegalArgumentException saying
 * which rule it breaks (Section's words), so the screen keeps the last good one. The presets are the standalone
 * editor's, corner for corner (surf-editor's section_edit.rs).
 */
public final class SectionDraft {
    private SectionDraft() {}

    /** Two corners closer than this (fractions of the size) are in the same place, for finding a mirror image. */
    static final double SAME = 1e-6;
    /** An edge within this many degrees of upright is a wall, not a surf face (as the standalone editor's). */
    static final double WALL_SPREAD = 0.5;

    /** The sections to start from. */
    public enum Preset {
        CIRCLE("Circle"), BOX("Box"), DROP("Drop"), V("V");

        private final String label;

        Preset(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }

        /** A closed circle (Section.DEFAULT_CORNERS) or box, or an open drop or V: each surfed inside. */
        public Section section() {
            double r = Section.REACH;
            return switch (this) {
                case CIRCLE -> Section.circle(Section.DEFAULT_CORNERS);
                case BOX -> of(true, -r, -r, r, -r, r, r, -r, r);
                case DROP -> of(false, -r / 2, r, -r, 0, 0, -r, r, 0, r / 2, r);
                case V -> of(false, -r, r, 0, -r, r, r);
            };
        }
    }

    /** How finely corners snap: to a step in blocks (OFF: anywhere). */
    public enum Snap {
        WHOLE(1, "whole blocks"), HALVES(0.5, "halves"), QUARTERS(0.25, "quarters"), EIGHTHS(0.125, "eighths"),
        SIXTEENTHS(0.0625, "sixteenths"), OFF(0, "off");

        private final double blocks;
        private final String label;

        Snap(double blocks, String label) {
            this.blocks = blocks;
            this.label = label;
        }

        public double blocks() {
            return blocks;
        }

        public String label() {
            return label;
        }

        /** The next snap (way 1 finer, -1 coarser), staying at either end. */
        public Snap step(int way) {
            Snap[] all = values();
            return all[Math.max(0, Math.min(all.length - 1, ordinal() + way))];
        }
    }

    /** What an edge's inside face is to a surfer. */
    public enum Face { FLOOR, SURF, WALL }

    /** An edge's inside face: its angle from flat (0 a floor facing up, 180 a ceiling) and what that makes it. */
    public record EdgeFace(double degrees, Face face) {}

    private static Section of(boolean closed, double... xy) {
        List<Section.Corner> pts = new ArrayList<>();
        for (int i = 0; i < xy.length; i += 2) pts.add(new Section.Corner(xy[i], xy[i + 1]));
        return new Section(pts, closed);
    }

    /** One coordinate (a fraction of size blocks) snapped to the step, within reach of the middle. */
    static double snap(double v, double size, Snap s) {
        double out = s.blocks() <= 0 ? v : Math.round(v * size / s.blocks()) * s.blocks() / size;
        return Math.max(-Section.REACH, Math.min(Section.REACH, out));
    }

    /** A corner at x, y (fractions of the width and height) snapped to the step. */
    public static Section.Corner snapped(double x, double y, double width, double height, Snap s) {
        return new Section.Corner(snap(x, width, s), snap(y, height, s));
    }

    /** The corner that's corner i's mirror image across the middle, or -1 (none, or corner i is on the middle). */
    public static int mirrorOf(List<Section.Corner> pts, int i) {
        Section.Corner c = pts.get(i);
        if (Math.abs(c.x()) <= SAME) return -1;
        for (int j = 0; j < pts.size(); j++) {
            Section.Corner o = pts.get(j);
            if (j != i && Math.abs(o.x() + c.x()) < SAME && Math.abs(o.y() - c.y()) < SAME) return j;
        }
        return -1;
    }

    private static Section.Corner mirrored(Section.Corner c) {
        return new Section.Corner(-c.x(), c.y());
    }

    private static boolean same(Section.Corner a, Section.Corner b) {
        return Math.abs(a.x() - b.x()) < SAME && Math.abs(a.y() - b.y()) < SAME;
    }

    /** Corner i moved to `to` (and its mirror image to match, when mirroring). */
    public static Section moved(Section s, int i, Section.Corner to, boolean mirror) {
        List<Section.Corner> pts = new ArrayList<>(s.points());
        int j = mirror ? mirrorOf(pts, i) : -1;
        pts.set(i, to);
        if (j >= 0) pts.set(j, mirrored(to));
        return new Section(pts, s.closed());
    }

    /**
     * A corner added on edge k (from corner k to the next), and when mirroring its mirror image on the edge that's
     * edge k's mirror image. An edge that's its own mirror image (one across the middle) gets both, in order along it.
     */
    public static Section added(Section s, int k, Section.Corner at, boolean mirror) {
        List<Section.Corner> pts = new ArrayList<>(s.points());
        int n = pts.size();
        Section.Corner p = pts.get(k), q = pts.get((k + 1) % n);
        int m = -1;
        if (mirror && Math.abs(at.x()) > SAME) {
            for (int e = 0; e < s.edges() && m < 0; e++) {
                if (same(pts.get(e), mirrored(q)) && same(pts.get((e + 1) % n), mirrored(p))) m = e;
            }
        }
        if (m < 0) {
            pts.add(k + 1, at);
        } else if (m == k) {
            // Both on one edge: the one nearer its start first.
            Section.Corner image = mirrored(at);
            boolean atFirst = Math.hypot(at.x() - p.x(), at.y() - p.y()) <= Math.hypot(image.x() - p.x(), image.y() - p.y());
            pts.add(k + 1, atFirst ? image : at);
            pts.add(k + 1, atFirst ? at : image);
        } else {
            // The later place first, so the earlier one's index still holds.
            if (m > k) {
                pts.add(m + 1, mirrored(at));
                pts.add(k + 1, at);
            } else {
                pts.add(k + 1, at);
                pts.add(m + 1, mirrored(at));
            }
        }
        return new Section(pts, s.closed());
    }

    /** Corner i taken away (and its mirror image, when mirroring). */
    public static Section removed(Section s, int i, boolean mirror) {
        List<Section.Corner> pts = new ArrayList<>(s.points());
        int j = mirror ? mirrorOf(pts, i) : -1;
        pts.remove(Math.max(i, j));
        if (j >= 0) pts.remove(Math.min(i, j));
        return new Section(pts, s.closed());
    }

    /** The section with its ends joined or not (open: the last corner doesn't join the first). */
    public static Section closed(Section s, boolean closed) {
        return new Section(s.points(), closed);
    }

    /**
     * Why a point this wide and high can't take the section though its corners keep the rules, or null: squashed,
     * an edge spans under the rule's angle round the centre once sized (Generator.shapeRefusal says the same).
     */
    public static String sizeProblem(Section s, double width, double height) {
        Profile p = Profile.RAMP.withSection(s);
        return Generator.twistRoom(p, width, height) < Section.MIN_EDGE_DEGREES ? Generator.SQUASH_REFUSAL : null;
    }

    /**
     * Each edge's inside face at this width and height, turned by the bank as the generator turns the ring
     * (Generator.ringOutline): counter-clockwise, the inside is left of each edge.
     */
    public static List<EdgeFace> faces(Section s, double width, double height, double bank) {
        List<Section.Corner> pts = s.points();
        double b = Math.toRadians(bank), cos = Math.cos(b), sin = Math.sin(b);
        double[][] at = new double[pts.size()][];
        for (int k = 0; k < at.length; k++) {
            double across = width * pts.get(k).x(), up = height * pts.get(k).y();
            at[k] = new double[] {across * cos + up * sin, -across * sin + up * cos};
        }
        List<EdgeFace> out = new ArrayList<>();
        for (int k = 0; k < s.edges(); k++) {
            double[] p = at[k], q = at[(k + 1) % at.length];
            double nx = -(q[1] - p[1]), ny = q[0] - p[0];
            double deg = Math.toDegrees(Math.acos(Math.max(-1, Math.min(1, ny / Math.max(Math.hypot(nx, ny), Double.MIN_VALUE)))));
            Face f = deg <= Node.STANDABLE_DEGREES ? Face.FLOOR : deg < Node.OVERHANG_DEGREES - WALL_SPREAD ? Face.SURF : Face.WALL;
            out.add(new EdgeFace(deg, f));
        }
        return out;
    }
}
