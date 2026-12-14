package net.martipops.surf.core.tex;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Valve Texture Format (VTF 7.0-7.5) to ARGB, one mip level only: {@link #decode(byte[], int)} picks the largest
 * mip no bigger than the size asked for and decodes just that (DXT1/3/5 and the plain 8-bit formats world
 * textures use). Frame 0, face 0, slice 0.
 */
public final class Vtf {
    /** A decoded image: {@code argb[y * width + x]}, 0xAARRGGBB. */
    public record Image(int width, int height, int[] argb) {}

    private static final int SIGNATURE = 0x00465456; // "VTF\0" little-endian
    // Header offsets (VTF 7.x).
    private static final int AT_WIDTH = 16, AT_FLAGS = 20, AT_FRAMES = 24, AT_HIGH_FORMAT = 52, AT_MIPS = 56,
        AT_LOW_FORMAT = 57, AT_LOW_W = 61, AT_LOW_H = 62, AT_DEPTH = 63, AT_RESOURCE_COUNT = 68, AT_RESOURCES = 80;
    private static final int RESOURCE_SIZE = 8;
    /** The resource tag of the high-res image data (VTF 7.3+). */
    private static final int TAG_HIGH_RES = 0x30;
    private static final int FLAG_ENVMAP = 0x4000;
    private static final int ENVMAP_FACES = 6;
    private static final int MINOR_DEPTH = 2, MINOR_RESOURCES = 3;
    private static final int NO_FORMAT = -1;

    // Formats (VTF's IMAGE_FORMAT_*).
    private static final int RGBA8888 = 0, ABGR8888 = 1, RGB888 = 2, BGR888 = 3, I8 = 5, IA88 = 6, ARGB8888 = 11,
        BGRA8888 = 12, DXT1 = 13, DXT3 = 14, DXT5 = 15, BGRX8888 = 16, DXT1_ONEBITALPHA = 20;
    private static final int BLOCK = 4, DXT1_BLOCK_BYTES = 8, DXT5_BLOCK_BYTES = 16;
    private static final int OPAQUE = 0xFF000000;

    private Vtf() {}

    /** Decodes the largest mip whose sides are both at most {@code maxSize} (the smallest mip if none is). */
    public static Image decode(byte[] file, int maxSize) throws IOException {
        ByteBuffer b = ByteBuffer.wrap(file).order(ByteOrder.LITTLE_ENDIAN);
        if (file.length < AT_RESOURCES || b.getInt(0) != SIGNATURE) throw new IOException("not a VTF");
        int minor = b.getInt(8);
        int headerSize = b.getInt(12);
        int width = Short.toUnsignedInt(b.getShort(AT_WIDTH)), height = Short.toUnsignedInt(b.getShort(AT_WIDTH + 2));
        int flags = b.getInt(AT_FLAGS);
        int frames = Math.max(1, Short.toUnsignedInt(b.getShort(AT_FRAMES)));
        int format = b.getInt(AT_HIGH_FORMAT);
        int mips = Math.max(1, Byte.toUnsignedInt(b.get(AT_MIPS)));
        int lowFormat = b.getInt(AT_LOW_FORMAT);
        int lowW = Byte.toUnsignedInt(b.get(AT_LOW_W)), lowH = Byte.toUnsignedInt(b.get(AT_LOW_H));
        int depth = minor >= MINOR_DEPTH ? Math.max(1, Short.toUnsignedInt(b.getShort(AT_DEPTH))) : 1;
        int faces = (flags & FLAG_ENVMAP) != 0 ? ENVMAP_FACES : 1;

        long highStart = -1;
        if (minor >= MINOR_RESOURCES) {
            int n = b.getInt(AT_RESOURCE_COUNT);
            for (int i = 0; i < n; i++) {
                int at = AT_RESOURCES + i * RESOURCE_SIZE;
                if (Byte.toUnsignedInt(b.get(at)) == TAG_HIGH_RES) highStart = Integer.toUnsignedLong(b.getInt(at + 4));
            }
        }
        if (highStart < 0) highStart = headerSize + (lowFormat == NO_FORMAT ? 0 : size(lowFormat, lowW, lowH));

        int mip = 0;
        while (mip < mips - 1 && Math.max(width >> mip, height >> mip) > maxSize) mip++;
        long at = highStart;
        for (int m = mips - 1; m > mip; m--) {
            at += (long) size(format, Math.max(1, width >> m), Math.max(1, height >> m)) * frames * faces * depth;
        }
        int w = Math.max(1, width >> mip), h = Math.max(1, height >> mip);
        if (at + size(format, w, h) > file.length) throw new IOException("VTF data runs past the file");
        return new Image(w, h, pixels(b, (int) at, format, w, h));
    }

    /** Bytes of one image in this format. */
    static int size(int format, int w, int h) throws IOException {
        int blocks = Math.max(1, (w + BLOCK - 1) / BLOCK) * Math.max(1, (h + BLOCK - 1) / BLOCK);
        return switch (format) {
            case DXT1, DXT1_ONEBITALPHA -> blocks * DXT1_BLOCK_BYTES;
            case DXT3, DXT5 -> blocks * DXT5_BLOCK_BYTES;
            case RGBA8888, ABGR8888, ARGB8888, BGRA8888, BGRX8888 -> w * h * 4;
            case RGB888, BGR888 -> w * h * 3;
            case IA88 -> w * h * 2;
            case I8 -> w * h;
            default -> throw new IOException("VTF format " + format + " not supported");
        };
    }

    private static int[] pixels(ByteBuffer b, int at, int format, int w, int h) throws IOException {
        int[] out = new int[w * h];
        switch (format) {
            case DXT1, DXT1_ONEBITALPHA, DXT3, DXT5 -> dxt(b, at, format, w, h, out);
            default -> {
                int bpp = size(format, 1, 1);
                for (int i = 0; i < w * h; i++) {
                    int p = at + i * bpp;
                    int c0 = u8(b, p), c1 = bpp > 1 ? u8(b, p + 1) : 0, c2 = bpp > 2 ? u8(b, p + 2) : 0, c3 = bpp > 3 ? u8(b, p + 3) : 0;
                    out[i] = switch (format) {
                        case RGBA8888 -> argb(c3, c0, c1, c2);
                        case ABGR8888 -> argb(c0, c3, c2, c1);
                        case ARGB8888 -> argb(c0, c1, c2, c3);
                        case BGRA8888 -> argb(c3, c2, c1, c0);
                        case BGRX8888 -> argb(0xFF, c2, c1, c0);
                        case RGB888 -> argb(0xFF, c0, c1, c2);
                        case BGR888 -> argb(0xFF, c2, c1, c0);
                        case IA88 -> argb(c1, c0, c0, c0);
                        default -> argb(0xFF, c0, c0, c0); // I8
                    };
                }
            }
        }
        return out;
    }

    private static void dxt(ByteBuffer b, int at, int format, int w, int h, int[] out) {
        int bw = Math.max(1, (w + BLOCK - 1) / BLOCK), bh = Math.max(1, (h + BLOCK - 1) / BLOCK);
        boolean dxt1 = format == DXT1 || format == DXT1_ONEBITALPHA;
        int blockBytes = dxt1 ? DXT1_BLOCK_BYTES : DXT5_BLOCK_BYTES;
        int[] colors = new int[4];
        int[] alphas = new int[8];
        for (int by = 0; by < bh; by++) {
            for (int bx = 0; bx < bw; bx++) {
                int p = at + (by * bw + bx) * blockBytes;
                long alphaBits = 0;
                if (format == DXT3) {
                    alphaBits = b.getLong(p);
                } else if (format == DXT5) {
                    alphas[0] = u8(b, p);
                    alphas[1] = u8(b, p + 1);
                    if (alphas[0] > alphas[1]) {
                        for (int i = 1; i < 7; i++) alphas[i + 1] = ((7 - i) * alphas[0] + i * alphas[1]) / 7;
                    } else {
                        for (int i = 1; i < 5; i++) alphas[i + 1] = ((5 - i) * alphas[0] + i * alphas[1]) / 5;
                        alphas[6] = 0;
                        alphas[7] = 0xFF;
                    }
                    for (int i = 0; i < 6; i++) alphaBits |= (long) u8(b, p + 2 + i) << (8 * i);
                }
                int c = dxt1 ? p : p + DXT1_BLOCK_BYTES;
                int c0 = Short.toUnsignedInt(b.getShort(c)), c1 = Short.toUnsignedInt(b.getShort(c + 2));
                colors[0] = rgb565(c0);
                colors[1] = rgb565(c1);
                if (c0 > c1 || !dxt1) {
                    colors[2] = mix(colors[0], colors[1], 2, 1, 3);
                    colors[3] = mix(colors[0], colors[1], 1, 2, 3);
                } else {
                    colors[2] = mix(colors[0], colors[1], 1, 1, 2);
                    colors[3] = 0; // transparent black
                }
                int bits = b.getInt(c + 4);
                for (int i = 0; i < BLOCK * BLOCK; i++) {
                    int x = bx * BLOCK + (i & 3), y = by * BLOCK + (i >> 2);
                    if (x >= w || y >= h) continue;
                    int idx = (bits >>> (2 * i)) & 3;
                    int rgb = colors[idx] & 0xFFFFFF;
                    int a;
                    if (format == DXT3) a = (int) ((alphaBits >>> (4 * i)) & 0xF) * 0x11;
                    else if (format == DXT5) a = alphas[(int) ((alphaBits >>> (3 * i)) & 7)];
                    else a = c0 <= c1 && idx == 3 ? 0 : 0xFF;
                    out[y * w + x] = (a << 24) | rgb;
                }
            }
        }
    }

    private static int rgb565(int c) {
        int r = (c >> 11) & 0x1F, g = (c >> 5) & 0x3F, bl = c & 0x1F;
        return OPAQUE | ((r << 3 | r >> 2) << 16) | ((g << 2 | g >> 4) << 8) | (bl << 3 | bl >> 2);
    }

    /** (a*wa + b*wb) / div per channel, opaque. */
    private static int mix(int a, int b, int wa, int wb, int div) {
        int r = (((a >> 16) & 0xFF) * wa + ((b >> 16) & 0xFF) * wb) / div;
        int g = (((a >> 8) & 0xFF) * wa + ((b >> 8) & 0xFF) * wb) / div;
        int bl = ((a & 0xFF) * wa + (b & 0xFF) * wb) / div;
        return OPAQUE | (r << 16) | (g << 8) | bl;
    }

    private static int argb(int a, int r, int g, int b) {
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    private static int u8(ByteBuffer b, int at) {
        return Byte.toUnsignedInt(b.get(at));
    }
}
