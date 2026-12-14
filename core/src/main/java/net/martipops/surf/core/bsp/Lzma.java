package net.martipops.surf.core.bsp;

import java.io.IOException;

/**
 * A plain LZMA decoder, for Source's compressed map lumps and pakfiles: the "LZMA" header (magic, actual size,
 * compressed size, 5 property bytes) then a raw LZMA stream. Written from the algorithm as Igor Pavlov's public-domain
 * LzmaSpec describes it, so core stays free of dependencies (a port can use any LZMA library instead).
 */
public final class Lzma {
    /** "LZMA" little-endian, the magic of a Source-compressed block. */
    public static final int MAGIC = 0x414D5A4C;
    /** The Source header: magic, actual size, compressed size, then the 5 property bytes. */
    public static final int HEADER_SIZE = 17;

    private static final int NUM_STATES = 12;
    private static final int POS_STATES_MAX = 1 << 4;
    private static final int LEN_LOW_BITS = 3, LEN_MID_BITS = 3, LEN_HIGH_BITS = 8;
    private static final int LEN_STATES = 4;
    private static final int POS_SLOT_BITS = 6;
    private static final int END_POS_MODEL_INDEX = 14;
    private static final int FULL_DISTANCES = 1 << (END_POS_MODEL_INDEX >> 1);
    private static final int ALIGN_BITS = 4;
    private static final int MATCH_MIN_LEN = 2;
    private static final int PROB_INIT = 1 << 10;
    private static final int TOP = 1 << 24;
    private static final int LIT_STATES_SIZE = 0x300;

    private Lzma() {}

    /** Whether data at offset starts a Source LZMA block. */
    public static boolean isBlock(byte[] data, int offset) {
        return data.length - offset >= HEADER_SIZE && le32(data, offset) == MAGIC;
    }

    /** Decodes the Source LZMA block at offset (magic first). */
    public static byte[] decodeBlock(byte[] data, int offset) throws IOException {
        if (!isBlock(data, offset)) throw new IOException("not an LZMA block");
        int actual = le32(data, offset + 4);
        int compressed = le32(data, offset + 8);
        if (actual < 0 || compressed < 0 || (long) offset + HEADER_SIZE + compressed > data.length) throw new IOException("LZMA block out of bounds");
        return decode(data, offset + 12, offset + HEADER_SIZE, offset + HEADER_SIZE + compressed, actual);
    }

    /** Decodes a raw stream: 5 property bytes at props, the stream in [from, to), exactly size bytes out. */
    public static byte[] decode(byte[] data, int props, int from, int to, int size) throws IOException {
        int d = data[props] & 0xFF;
        if (d >= 9 * 5 * 5) throw new IOException("bad LZMA properties");
        int lc = d % 9, lp = (d / 9) % 5, pb = d / 45;
        return new Decoder(data, from, to, lc, lp, pb).run(size);
    }

    static int le32(byte[] b, int at) {
        return (b[at] & 0xFF) | (b[at + 1] & 0xFF) << 8 | (b[at + 2] & 0xFF) << 16 | (b[at + 3] & 0xFF) << 24;
    }

    private static final class Decoder {
        final byte[] in;
        int at;
        final int end;
        int range = 0xFFFFFFFF, code;
        final int lc, lp, pb;
        final short[] literal;
        final short[] isMatch = probs(NUM_STATES << 4), isRep = probs(NUM_STATES), isRepG0 = probs(NUM_STATES),
            isRepG1 = probs(NUM_STATES), isRepG2 = probs(NUM_STATES), isRep0Long = probs(NUM_STATES << 4);
        final short[][] posSlot = new short[LEN_STATES][];
        final short[] posSpecial = probs(1 + FULL_DISTANCES - END_POS_MODEL_INDEX);
        final short[] align = probs(1 << ALIGN_BITS);
        final Len len = new Len(), repLen = new Len();

        Decoder(byte[] in, int from, int to, int lc, int lp, int pb) throws IOException {
            this.in = in;
            this.at = from;
            this.end = to;
            this.lc = lc;
            this.lp = lp;
            this.pb = pb;
            literal = probs(LIT_STATES_SIZE << (lc + lp));
            for (int i = 0; i < LEN_STATES; i++) posSlot[i] = probs(1 << POS_SLOT_BITS);
            if (next() != 0) throw new IOException("bad LZMA stream start");
            for (int i = 0; i < 4; i++) code = code << 8 | next();
        }

        static short[] probs(int n) {
            short[] p = new short[n];
            java.util.Arrays.fill(p, (short) PROB_INIT);
            return p;
        }

        int next() throws IOException {
            if (at >= end) throw new IOException("LZMA stream truncated");
            return in[at++] & 0xFF;
        }

        void normalize() throws IOException {
            if (Integer.compareUnsigned(range, TOP) < 0) {
                range <<= 8;
                code = code << 8 | next();
            }
        }

        int bit(short[] p, int i) throws IOException {
            int prob = p[i];
            int bound = (range >>> 11) * prob;
            int b;
            if (Integer.compareUnsigned(code, bound) < 0) {
                p[i] = (short) (prob + (((1 << 11) - prob) >>> 5));
                range = bound;
                b = 0;
            } else {
                p[i] = (short) (prob - (prob >>> 5));
                code -= bound;
                range -= bound;
                b = 1;
            }
            normalize();
            return b;
        }

        int direct(int n) throws IOException {
            int res = 0;
            for (int i = 0; i < n; i++) {
                range >>>= 1;
                code -= range;
                int t = -(code >>> 31);
                code += range & t;
                res = (res << 1) + (t + 1);
                normalize();
            }
            return res;
        }

        int tree(short[] p, int base, int bits) throws IOException {
            int m = 1;
            for (int i = 0; i < bits; i++) m = (m << 1) + bit(p, base + m);
            return m - (1 << bits);
        }

        int reverseTree(short[] p, int base, int bits) throws IOException {
            int m = 1, sym = 0;
            for (int i = 0; i < bits; i++) {
                int b = bit(p, base + m);
                m = (m << 1) + b;
                sym |= b << i;
            }
            return sym;
        }

        final class Len {
            final short[] choice = probs(2);
            final short[] low = probs(POS_STATES_MAX << LEN_LOW_BITS), mid = probs(POS_STATES_MAX << LEN_MID_BITS);
            final short[] high = probs(1 << LEN_HIGH_BITS);

            int decode(int posState) throws IOException {
                if (bit(choice, 0) == 0) return tree(low, posState << LEN_LOW_BITS, LEN_LOW_BITS);
                if (bit(choice, 1) == 0) return (1 << LEN_LOW_BITS) + tree(mid, (posState << LEN_MID_BITS), LEN_MID_BITS);
                return (1 << LEN_LOW_BITS) + (1 << LEN_MID_BITS) + tree(high, 0, LEN_HIGH_BITS);
            }
        }

        byte[] run(int size) throws IOException {
            byte[] out = new byte[size];
            int pos = 0, state = 0;
            int rep0 = 0, rep1 = 0, rep2 = 0, rep3 = 0;
            int pbMask = (1 << pb) - 1, lpMask = (1 << lp) - 1;
            while (pos < size) {
                int posState = pos & pbMask;
                if (bit(isMatch, (state << 4) + posState) == 0) {
                    int prev = pos > 0 ? out[pos - 1] & 0xFF : 0;
                    int base = LIT_STATES_SIZE * (((pos & lpMask) << lc) + (prev >>> (8 - lc)));
                    int sym = 1;
                    if (state >= 7) {
                        if (rep0 >= pos) throw new IOException("LZMA distance past the start");
                        int matchByte = out[pos - rep0 - 1] & 0xFF;
                        do {
                            int matchBit = (matchByte >>> 7) & 1;
                            matchByte <<= 1;
                            int b = bit(literal, base + ((1 + matchBit) << 8) + sym);
                            sym = (sym << 1) | b;
                            if (matchBit != b) break;
                        } while (sym < 0x100);
                    }
                    while (sym < 0x100) sym = (sym << 1) | bit(literal, base + sym);
                    out[pos++] = (byte) sym;
                    state = state < 4 ? 0 : state < 10 ? state - 3 : state - 6;
                    continue;
                }
                int n;
                if (bit(isRep, state) != 0) {
                    if (pos == 0) throw new IOException("LZMA rep at the start");
                    if (bit(isRepG0, state) == 0) {
                        if (bit(isRep0Long, (state << 4) + posState) == 0) {
                            state = state < 7 ? 9 : 11;
                            out[pos] = out[pos - rep0 - 1];
                            pos++;
                            continue;
                        }
                    } else {
                        int dist;
                        if (bit(isRepG1, state) == 0) {
                            dist = rep1;
                        } else {
                            if (bit(isRepG2, state) == 0) {
                                dist = rep2;
                            } else {
                                dist = rep3;
                                rep3 = rep2;
                            }
                            rep2 = rep1;
                        }
                        rep1 = rep0;
                        rep0 = dist;
                    }
                    n = repLen.decode(posState);
                    state = state < 7 ? 8 : 11;
                } else {
                    rep3 = rep2;
                    rep2 = rep1;
                    rep1 = rep0;
                    n = len.decode(posState);
                    state = state < 7 ? 7 : 10;
                    rep0 = distance(n);
                    if (rep0 == -1) break; // end marker
                }
                n += MATCH_MIN_LEN;
                if (Integer.compareUnsigned(rep0, pos) >= 0) throw new IOException("LZMA distance past the start");
                for (int i = 0; i < n && pos < size; i++, pos++) out[pos] = out[pos - rep0 - 1];
            }
            if (pos != size) throw new IOException("LZMA stream ended early: " + pos + " of " + size);
            return out;
        }

        int distance(int n) throws IOException {
            int slot = tree(posSlot[Math.min(n, LEN_STATES - 1)], 0, POS_SLOT_BITS);
            if (slot < 4) return slot;
            int direct = (slot >>> 1) - 1;
            int dist = (2 | (slot & 1)) << direct;
            if (slot < END_POS_MODEL_INDEX) return dist + reverseTree(posSpecial, dist - slot, direct);
            dist += direct(direct - ALIGN_BITS) << ALIGN_BITS;
            return dist + reverseTree(align, 0, ALIGN_BITS);
        }
    }
}
