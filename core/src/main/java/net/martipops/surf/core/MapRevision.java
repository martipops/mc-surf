package net.martipops.surf.core;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * A saved map's revision (format 2, docs/maps.md): SHA-256 over everything in the file that play reads, exactly as
 * decoded, in the map's own blocks before any placement. Placing, turning or scaling a map never changes it, and
 * nothing that only changes looks (name, author, colours, blocks, signs, the graph) is in it.
 *
 * <p>Order counts: the tracer takes the first of tied hits and zones are handled in turn, so the same brushes in
 * another order are another map. Values are the exact doubles play uses; only −0 is written as 0. A built course's
 * CourseRevision is a different thing with its own key (it hashes a world, this hashes a file).
 */
public final class MapRevision {
    /** The canonical form's version: a change to what's hashed is a new version, never a silent one. */
    public static final int VERSION = 1;
    /** Hex digits in a board key's short revision (the full digest is kept beside the board). */
    public static final int SHORT_DIGITS = 12;
    private static final String TAG = "mcsurf-map-revision";

    private MapRevision() {}

    /** The full revision of a map (64 lower-case hex digits) at its own scale, units per block. */
    public static String of(SurfMap m, double unitsPerBlock) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeUTF(TAG);
            out.writeInt(VERSION);
            num(out, unitsPerBlock);
            num(out, m.spawn.x);
            num(out, m.spawn.y);
            num(out, m.spawn.z);
            num(out, m.spawnYaw);
            out.writeInt(m.brushes.size());
            for (Brush b : m.brushes) {
                out.writeBoolean(b.solid);
                out.writeInt(b.sides.length);
                for (double v : b.sides) num(out, v);
            }
            out.writeInt(m.zones.size());
            for (Zone z : m.zones) zone(out, z);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes.toByteArray()));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is part of every Java", e);
        }
    }

    /** The short revision a board key carries. */
    public static String shortKey(String revision) {
        return revision.substring(0, SHORT_DIGITS);
    }

    private static void zone(DataOutputStream out, Zone z) throws IOException {
        out.writeUTF(z.kind().name());
        out.writeInt(z.track());
        out.writeInt(z.index());
        out.writeUTF(z.filter().name());
        for (double v : new double[] {z.minX(), z.minY(), z.minZ(), z.maxX(), z.maxY(), z.maxZ(), z.destX(), z.destY(), z.destZ()}) num(out, v);
        num(out, z.yaw());
        out.writeInt(z.shapes().size());
        for (double[] s : z.shapes()) {
            out.writeInt(s.length);
            for (double v : s) num(out, v);
        }
    }

    /** A value exactly, with −0 as 0 (they play the same). */
    private static void num(DataOutputStream out, double v) throws IOException {
        out.writeLong(Double.doubleToLongBits(v == 0 ? 0.0 : v));
    }
}
