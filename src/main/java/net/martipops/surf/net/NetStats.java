package net.martipops.surf.net;

import java.util.Map;
import java.util.TreeMap;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/**
 * Our packets' sizes for the perf pass (scripts/play.sh perf, -Dmcsurf.perf): each payload sent through Platform is
 * encoded once more with its own codec to measure it, since single player hands payloads over without encoding them.
 * Off (nothing done) unless that property is set. Counts per payload type and direction.
 */
public final class NetStats {
    /** Whether sends are measured. */
    public static final boolean ON = Boolean.getBoolean("mcsurf.perf");

    /** Count, total bytes and the largest one, for one payload type one way. */
    public static final class Line {
        public long count, bytes, largest;
    }

    private static final Map<String, Line> lines = new TreeMap<>();
    private static final Map<Class<?>, StreamCodec<FriendlyByteBuf, CustomPacketPayload>> codecs = new java.util.HashMap<>();

    private NetStats() {}

    /** A payload sent: to the client (server side) or to the server. */
    public static void sent(CustomPacketPayload payload, boolean toClient) {
        if (!ON) return;
        int size = size(payload);
        synchronized (lines) {
            Line l = lines.computeIfAbsent((toClient ? "to client " : "to server ") + payload.type().id().getPath(), k -> new Line());
            l.count++;
            if (size >= 0) {
                l.bytes += size;
                l.largest = Math.max(l.largest, size);
            }
        }
    }

    /** A copy of the counts so far, by "to client <type>" / "to server <type>". */
    public static Map<String, Line> snapshot() {
        synchronized (lines) {
            Map<String, Line> out = new TreeMap<>();
            lines.forEach((k, v) -> {
                Line c = new Line();
                c.count = v.count;
                c.bytes = v.bytes;
                c.largest = v.largest;
                out.put(k, c);
            });
            return out;
        }
    }

    public static void reset() {
        synchronized (lines) {
            lines.clear();
        }
    }

    /** The payload's encoded size in bytes (its record's static CODEC), or -1 if it has none we can use. */
    @SuppressWarnings("unchecked")
    private static int size(CustomPacketPayload payload) {
        StreamCodec<FriendlyByteBuf, CustomPacketPayload> codec;
        synchronized (codecs) {
            codec = codecs.computeIfAbsent(payload.getClass(), c -> {
                try {
                    return (StreamCodec<FriendlyByteBuf, CustomPacketPayload>) c.getField("CODEC").get(null);
                } catch (ReflectiveOperationException | ClassCastException e) {
                    return null;
                }
            });
        }
        if (codec == null) return -1;
        FriendlyByteBuf buf = new FriendlyByteBuf(io.netty.buffer.Unpooled.buffer());
        try {
            codec.encode(buf, payload);
            return buf.readableBytes();
        } catch (RuntimeException e) {
            return -1;
        } finally {
            buf.release();
        }
    }
}
