package net.martipops.surf.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.martipops.surf.SurfMod;
import net.martipops.surf.core.Brush;
import net.martipops.surf.core.BrushSet;
import net.martipops.surf.core.Decor;
import net.martipops.surf.core.FaceCull;
import net.martipops.surf.core.Zone;
import net.martipops.surf.core.Shapes;
import net.martipops.surf.core.V3;
import net.martipops.surf.core.tex.TextureLibrary;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.world.phys.Vec3;
import net.minecraft.client.renderer.SubmitNodeCollector;

/** Draws the brushes as flat-shaded polygons, and the building selection as thin bars. */
final class BrushRenderer {
    private static final Identifier WHITE = Identifier.fromNamespaceAndPath(SurfMod.ID, "textures/misc/white.png");
    /** A faint world-aligned grid on the ramps, so speed can be seen; the texture repeats (no .mcmeta clamp). */
    private static final Identifier GRID = Identifier.fromNamespaceAndPath(SurfMod.ID, "textures/misc/grid.png");
    /** Blocks per grid tile. */
    private static final float GRID_BLOCKS = 2f;
    /** Edge bars of the selection box, in blocks. */
    private static final float BAR = 0.04f;
    private static final int SELECTION_COLOUR = 0xFFFFD040;
    private static final int SPLINE_COLOUR = 0xFF40E0FF;
    private static final int START_COLOUR = 0xFF40E060;
    private static final int END_COLOUR = 0xFFE04040;
    private static final int CHECKPOINT_COLOUR = 0xFFE0C040;

    /**
     * One polygon ready to draw: corners (x, y, z per corner), normal, colour with shading baked in, and either the
     * map's own texture with its UVs (u, v per corner) or null for the grid.
     */
    private record Poly(float[] xyz, float nx, float ny, float nz, int argb, double cx, double cy, double cz, double radius,
                        Identifier texture, float[] uv) {}

    /** A draw call's key: the texture (GRID for untextured faces) and how it blends. */
    private record Group(Identifier texture, TextureLibrary.Blend blend) {
        RenderType renderType() {
            return switch (blend) {
                case OPAQUE -> RenderTypes.entitySolid(texture);
                case CUTOUT -> RenderTypes.entityCutout(texture);
                case TRANSLUCENT -> RenderTypes.entityTranslucent(texture);
            };
        }
    }

    /** Polygons by group, opaque ones first and translucent last (drawn over what's behind them). */
    private static Map<Group, List<Poly>> mesh = Map.of();
    private static int meshVersion = -1, meshTextures = -1;
    private static boolean meshTexturesOn;
    private static BrushSet meshOf;

    private BrushRenderer() {}

    /**
     * Whether faces inside or pressed against an opaque brush are left out (FaceCull). Always, but for the z-fighting
     * screenshots (ZFightShots), which take each view with it off as well, for a before and after.
     */
    static boolean hideCovered = true;
    private static boolean meshHideCovered = true;

    private static Map<Group, List<Poly>> mesh(BrushSet set) {
        int textures = MapTextures.version();
        boolean on = ClientConfig.mapTextures;
        int decorNow = SurfClient.decorVersion();
        if (set == meshOf && set.version() == meshVersion && textures == meshTextures && on == meshTexturesOn
            && hideCovered == meshHideCovered && decorNow == meshDecor) return mesh;
        meshHideCovered = hideCovered;
        meshDecor = decorNow;
        Map<Group, List<Poly>> out = new java.util.TreeMap<>(java.util.Comparator.comparing((Group g) -> g.blend())
            .thenComparing(g -> g.texture().toString()));
        // Drawn faces only (not a map's nodraw, clip or sky faces), each overlap of faces in one plane once, and none
        // inside or pressed against a brush drawn opaque: faces a hair apart flicker (FaceCull).
        for (FaceCull.Piece piece : culled(set, on)) {
            Brush.Face f = piece.face();
            List<V3> pts = piece.points();
            Look look = look(f, on);
            Identifier tex = look.texture();
            TextureLibrary.Blend blend = look.blend();
            int alpha = look.alpha();
            float[] uv = null;
            if (tex != null) {
                uv = new float[pts.size() * 2];
                for (int i = 0; i < pts.size(); i++) {
                    uv[i * 2] = (float) f.texture().u(pts.get(i));
                    uv[i * 2 + 1] = (float) f.texture().v(pts.get(i));
                }
            }
            float[] xyz = new float[pts.size() * 3];
            double cx = 0, cy = 0, cz = 0;
            for (int i = 0; i < pts.size(); i++) {
                V3 p = pts.get(i);
                xyz[i * 3] = (float) p.x;
                xyz[i * 3 + 1] = (float) p.y;
                xyz[i * 3 + 2] = (float) p.z;
                cx += p.x; cy += p.y; cz += p.z;
            }
            cx /= pts.size(); cy /= pts.size(); cz /= pts.size();
            double r = 0;
            for (V3 p : pts) r = Math.max(r, Math.sqrt((p.x - cx) * (p.x - cx) + (p.y - cy) * (p.y - cy) + (p.z - cz) * (p.z - cz)));
            V3 n = f.normal();
            // Minecraft-like face shading: tops bright, sides dimmer, bottoms darkest.
            double shade = n.y >= 0 ? 0.75 + 0.25 * n.y : 0.75 + 0.25 * n.y * 0.8;
            shade *= 0.92 + 0.08 * Math.abs(n.x);
            // A textured face takes its colour from the texture: only the shading tints it.
            int argb = shadeColour(tex == null ? f.argb() : WHITE_RGB, shade) & 0x00FFFFFF | alpha << 24;
            out.computeIfAbsent(new Group(tex == null ? GRID : tex, blend), k -> new ArrayList<>())
                .add(new Poly(xyz, (float) n.x, (float) n.y, (float) n.z, argb, cx, cy, cz, r, tex, uv));
        }
        for (Decor d : SurfClient.decor()) decorPolys(d, on, out);
        mesh = out;
        meshVersion = set.version();
        meshTextures = textures;
        meshTexturesOn = on;
        meshOf = set;
        return out;
    }

    /*
     * FaceCull's pieces, kept apart from the mesh: the cull (most of a rebuild: about 0.7 s on a big map) depends only on
     * the brushes and which faces are opaque, so decor arriving, or textures decoding that change no face's opacity,
     * rebuild the polygons from the same pieces.
     */
    private static List<FaceCull.Piece> culled = List.of();
    private static BrushSet culledOf;
    private static int culledVersion = -1;
    private static boolean culledHide;
    private static long culledOpaque;
    /** Culls slower than this (ms) are logged. */
    private static final long SLOW_CULL_MS = 50;

    private static List<FaceCull.Piece> culled(BrushSet set, boolean on) {
        long opaque = opaqueSignature(set, on);
        if (set == culledOf && set.version() == culledVersion && hideCovered == culledHide && opaque == culledOpaque) return culled;
        long start = System.nanoTime();
        culled = FaceCull.visible(set.all(), FaceCull.PLANE_EPS, f -> hideCovered && look(f, on).opaque());
        long ms = (System.nanoTime() - start) / 1_000_000;
        if (ms >= SLOW_CULL_MS) SurfMod.LOG.info("Face cull: {} brushes, {} pieces in {} ms", set.size(), culled.size(), ms);
        culledOf = set;
        culledVersion = set.version();
        culledHide = hideCovered;
        culledOpaque = opaque;
        return culled;
    }

    /** Which drawn faces count as opaque (what FaceCull's hiding depends on), as one number. */
    private static long opaqueSignature(BrushSet set, boolean on) {
        long h = 1;
        for (Brush b : set.all()) {
            for (Brush.Face f : b.faces()) {
                if (f.drawn()) h = h * OPAQUE_HASH + (look(f, on).opaque() ? 1 : 2);
            }
        }
        return h;
    }

    private static final long OPAQUE_HASH = 1_000_003;

    /**
     * A map's decor triangles as polygons, looked up and shaded as faces are (in their material, lit by which way
     * they face). Not face-culled: decor isn't brushes and hides nothing.
     */
    private static void decorPolys(Decor d, boolean on, Map<Group, List<Poly>> out) {
        for (int i = 0; i < d.triangles(); i++) {
            V3 a = d.corner(i, 0), b = d.corner(i, 1), c = d.corner(i, 2);
            V3 cross = b.sub(a).cross(c.sub(a));
            double len = cross.length();
            if (len < MIN_DECOR_AREA) continue;
            V3 n = cross.mul(1 / len);
            Look look = look(d.material(i), on);
            Identifier tex = look.texture();
            float[] xyz = {(float) a.x, (float) a.y, (float) a.z, (float) b.x, (float) b.y, (float) b.z, (float) c.x, (float) c.y, (float) c.z};
            float[] uv = tex == null ? null : new float[] {d.u(i, 0), d.v(i, 0), d.u(i, 1), d.v(i, 1), d.u(i, 2), d.v(i, 2)};
            double cx = (a.x + b.x + c.x) / 3, cy = (a.y + b.y + c.y) / 3, cz = (a.z + b.z + c.z) / 3;
            double r = Math.max(a.sub(new V3(cx, cy, cz)).length(), Math.max(b.sub(new V3(cx, cy, cz)).length(), c.sub(new V3(cx, cy, cz)).length()));
            double shade = n.y >= 0 ? 0.75 + 0.25 * n.y : 0.75 + 0.25 * n.y * 0.8;
            shade *= 0.92 + 0.08 * Math.abs(n.x);
            int argb = shadeColour(tex == null ? DECOR_COLOUR : WHITE_RGB, shade) & 0x00FFFFFF | look.alpha() << 24;
            out.computeIfAbsent(new Group(tex == null ? GRID : tex, look.blend()), k -> new ArrayList<>())
                .add(new Poly(xyz, (float) n.x, (float) n.y, (float) n.z, argb, cx, cy, cz, r, tex, uv));
        }
    }

    /** Decor triangles smaller than this (twice the area, blocks squared) are left out; untextured decor's colour. */
    private static final double MIN_DECOR_AREA = 1e-9;
    private static final int DECOR_COLOUR = 0xB0B0B0;
    private static int meshDecor = -1;

    /** How a face is drawn: its texture (null: the grid), how it blends, and its alpha. */
    private record Look(Identifier texture, TextureLibrary.Blend blend, int alpha) {
        /** Nothing shows through it. */
        boolean opaque() {
            return blend == TextureLibrary.Blend.OPAQUE && alpha == 0xFF;
        }
    }

    private static Look look(Brush.Face f, boolean texturesOn) {
        return look(f.texture() == null ? null : f.texture().material(), texturesOn);
    }

    private static Look look(String material, boolean texturesOn) {
        // Block textures (generated ramps) are the game's own: drawn whatever the map-textures setting says.
        boolean block = net.martipops.surf.core.gen.Palette.texture(material) != null;
        Identifier tex = material == null || !texturesOn && !block ? null : MapTextures.texture(material);
        TextureLibrary.Blend blend = material == null ? TextureLibrary.Blend.OPAQUE : MapTextures.blend(material);
        // Without its texture a cut-out face (a fence, a grate) has nothing to cut by: drawn solid.
        if (tex == null && blend == TextureLibrary.Blend.CUTOUT) blend = TextureLibrary.Blend.OPAQUE;
        int alpha = material == null ? 0xFF : MapTextures.alpha(material, tex != null);
        return new Look(tex, blend, alpha);
    }

    private static final int WHITE_RGB = 0xFFFFFF;

    private static int shadeColour(int rgb, double k) {
        int r = (int) Math.min(255, ((rgb >> 16) & 0xFF) * k);
        int g = (int) Math.min(255, ((rgb >> 8) & 0xFF) * k);
        int b = (int) Math.min(255, (rgb & 0xFF) * k);
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    /** The brushes, the selection and the timer zones as entity-pass geometry (Sodium and Iris draw it as entities). */
    static void submit(SubmitNodeCollector collector, PoseStack ps) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return;
        Map<Group, List<Poly>> byTexture = mesh(SurfClient.brushes());
        SurfClient.SelectionView sel = SurfClient.selection();
        net.martipops.surf.net.SurfNet.Preview preview = SurfClient.preview();
        Vec3 cam = mc.gameRenderer.getMainCamera().position();
        if (ReplayView.active()) collector.submitCustomGeometry(ps, RenderTypes.entitySolid(WHITE), (pose, buf) -> ReplayView.draw(pose, buf, cam));
        else if (HistoryGhost.active()) collector.submitCustomGeometry(ps, RenderTypes.entitySolid(WHITE), (pose, buf) -> HistoryGhost.draw(pose, buf, cam));
        if (byTexture.isEmpty() && sel == null && preview == null && !BuildView.active()) return;
        double maxDist = Math.max(128, mc.options.getEffectiveRenderDistance() * 16.0 + 64);
        double maxDistSq = maxDist * maxDist;
        for (var group : byTexture.entrySet()) {
            List<Poly> polys = group.getValue();
            collector.submitCustomGeometry(ps, group.getKey().renderType(), (pose, buf) -> {
                for (Poly p : polys) {
                    double dx = p.cx - cam.x, dy = p.cy - cam.y, dz = p.cz - cam.z;
                    double reach = maxDist + p.radius;
                    if (dx * dx + dy * dy + dz * dz > reach * reach && p.radius * p.radius < maxDistSq) continue;
                    polygon(pose, buf, p, cam);
                }
            });
        }
        if (BuildView.active()) collector.submitCustomGeometry(ps, RenderTypes.entitySolid(WHITE), (pose, buf) -> buildView(pose, buf, cam));
        boolean timerZones = false;
        for (Zone z : SurfClient.zones()) timerZones |= z.timer();
        if (sel != null || timerZones || preview != null) {
            collector.submitCustomGeometry(ps, RenderTypes.entitySolid(WHITE), (pose, buf) -> {
                if (sel != null) selection(pose, buf, sel, cam);
                if (preview != null) preview(pose, buf, cam, preview);
                for (Zone z : SurfClient.zones()) {
                    if (!z.timer()) continue;
                    int argb = z.kind() == Zone.Kind.START ? START_COLOUR : z.kind() == Zone.Kind.END ? END_COLOUR : CHECKPOINT_COLOUR;
                    outline(pose, buf, cam, z.minX(), z.minY(), z.minZ(), z.maxX(), z.maxY(), z.maxZ(), argb);
                }
            });
        }
    }

    /** A polygon as a fan of quads (the last corner repeated where a triangle remains). */
    private static void polygon(PoseStack.Pose pose, VertexConsumer buf, Poly p, Vec3 cam) {
        float[] v = p.xyz;
        int n = v.length / 3;
        float ox = (float) cam.x, oy = (float) cam.y, oz = (float) cam.z;
        for (int i = 1; i + 1 < n; i += 2) {
            int c = Math.min(i + 2, n - 1);
            vertex(pose, buf, v, 0, ox, oy, oz, p);
            vertex(pose, buf, v, i, ox, oy, oz, p);
            vertex(pose, buf, v, i + 1, ox, oy, oz, p);
            vertex(pose, buf, v, c, ox, oy, oz, p);
        }
    }

    private static void vertex(PoseStack.Pose pose, VertexConsumer buf, float[] v, int i, float ox, float oy, float oz, Poly p) {
        float x = v[i * 3], y = v[i * 3 + 1], z = v[i * 3 + 2];
        float u, w;
        if (p.uv != null) {
            // The map's own texture, mapped as in the game.
            u = p.uv[i * 2];
            w = p.uv[i * 2 + 1];
        } else {
            // Grid UVs: the face projected on the axis plane it faces most.
            float ax = Math.abs(p.nx), ay = Math.abs(p.ny), az = Math.abs(p.nz);
            if (ay >= ax && ay >= az) { u = x; w = z; }
            else if (ax >= az) { u = z; w = y; }
            else { u = x; w = y; }
            u /= GRID_BLOCKS;
            w /= GRID_BLOCKS;
        }
        buf.addVertex(pose, (float) (x - (double) ox), (float) (y - (double) oy), (float) (z - (double) oz))
            .setColor(p.argb)
            .setUv(u, w)
            .setOverlay(OverlayTexture.NO_OVERLAY)
            .setLight(LightCoordsUtil.FULL_BRIGHT)
            .setNormal(pose, p.nx, p.ny, p.nz);
    }

    private static void selection(PoseStack.Pose pose, VertexConsumer buf, SurfClient.SelectionView s, Vec3 cam) {
        if (s.pos1() != null && s.pos2() != null) {
            BlockPos a = s.pos1(), b = s.pos2();
            double x0 = Math.min(a.getX(), b.getX()), y0 = Math.min(a.getY(), b.getY()), z0 = Math.min(a.getZ(), b.getZ());
            double x1 = Math.max(a.getX(), b.getX()) + 1, y1 = Math.max(a.getY(), b.getY()) + 1, z1 = Math.max(a.getZ(), b.getZ()) + 1;
            double[] xs = {x0, x1}, ys = {y0, y1}, zs = {z0, z1};
            for (double y : ys) for (double z : zs) bar(pose, buf, cam, x0, y, z, x1, y, z, SELECTION_COLOUR);
            for (double x : xs) for (double z : zs) bar(pose, buf, cam, x, y0, z, x, y1, z, SELECTION_COLOUR);
            for (double x : xs) for (double y : ys) bar(pose, buf, cam, x, y, z0, x, y, z1, SELECTION_COLOUR);
        }
        for (BlockPos c : new BlockPos[] {s.pos1(), s.pos2()}) {
            if (c != null) cube(pose, buf, cam, c.getX() + 0.5, c.getY() + 0.5, c.getZ() + 0.5, 0.52, 0x80FFD040 | 0xFF000000);
        }
        List<BlockPos> pts = s.spline();
        for (BlockPos p : pts) cube(pose, buf, cam, p.getX() + 0.5, p.getY(), p.getZ() + 0.5, 0.15, SPLINE_COLOUR);
        if (pts.size() >= 2) splinePreview(pose, buf, cam, pts, s.width(), s.height());
    }

    /** Every this many curve samples, a cross-section of the previewed ramp. */
    private static final int PREVIEW_RIB_EVERY = 4;
    private static final int PREVIEW_BASE_COLOUR = 0xFF2090B0;

    /** The ramp the spline will build: its ridge curve, both base edges and a cross-section now and then. */
    private static void splinePreview(PoseStack.Pose pose, VertexConsumer buf, Vec3 cam, List<BlockPos> pts, double width, double height) {
        List<V3> ctrl = new java.util.ArrayList<>();
        for (BlockPos p : pts) ctrl.add(new V3(p.getX() + 0.5, p.getY(), p.getZ() + 0.5));
        List<V3> curve = Shapes.sample(ctrl);
        V3[] prev = null;
        for (int i = 0; i < curve.size(); i++) {
            V3 a = curve.get(Math.max(0, i - 1)), b = curve.get(Math.min(curve.size() - 1, i + 1));
            V3 r = curve.get(i);
            V3[] base = Shapes.baseCorners(r, b.sub(a), width, height);
            if (prev != null) {
                line(pose, buf, cam, curve.get(i - 1), r, SPLINE_COLOUR);
                line(pose, buf, cam, prev[0], base[0], PREVIEW_BASE_COLOUR);
                line(pose, buf, cam, prev[1], base[1], PREVIEW_BASE_COLOUR);
            }
            if (i % PREVIEW_RIB_EVERY == 0 || i == curve.size() - 1) {
                line(pose, buf, cam, r, base[0], PREVIEW_BASE_COLOUR);
                line(pose, buf, cam, r, base[1], PREVIEW_BASE_COLOUR);
            }
            prev = base;
        }
    }

    /** A thin line between two points: two crossed ribbons, so it shows from any side (the replay viewer's too). */
    static void line(PoseStack.Pose pose, VertexConsumer buf, Vec3 cam, V3 a, V3 b, int argb) {
        V3 d = b.sub(a);
        if (d.lengthSq() < 1e-12) return;
        V3 dir = d.normalized();
        V3 u = (Math.abs(dir.y) < 0.9 ? V3.UP : new V3(1, 0, 0)).cross(dir).normalized().mul(BAR);
        V3 w = dir.cross(u).normalized().mul(BAR);
        for (V3 off : new V3[] {u, w}) {
            float ax = (float) (a.x - cam.x), ay = (float) (a.y - cam.y), az = (float) (a.z - cam.z);
            float bx = (float) (b.x - cam.x), by = (float) (b.y - cam.y), bz = (float) (b.z - cam.z);
            float ox = (float) off.x, oy = (float) off.y, oz = (float) off.z;
            quad(pose, buf, argb, 0, 1, 0, ax - ox, ay - oy, az - oz, bx - ox, by - oy, bz - oz, bx + ox, by + oy, bz + oz, ax + ox, ay + oy, az + oz);
            quad(pose, buf, argb, 0, 1, 0, ax + ox, ay + oy, az + oz, bx + ox, by + oy, bz + oz, bx - ox, by - oy, bz - oz, ax - ox, ay - oy, az - oz);
        }
    }

    /** Build view: a point's post (half size, blocks), the selected point's outline, the link colour, the ghost. */
    private static final double POST = 0.15, SELECTED_OUTLINE = 0.35, GHOST = 0.2;
    private static final int LINK_COLOUR = 0xFFFFD34D, SELECTED_COLOUR = 0xFFFFFFFF, GHOST_COLOUR = 0xB0FFFFFF, PICKED_COLOUR = 0xFFFF8A3D;
    /** A link's direction mark sits this far along it (from its start). */
    private static final double DIRECTION_MARK = 0.65;
    private static final int OPAQUE = 0xFF000000;

    /** A segment's bend handle (half size, blocks), its colour, and its colour when picked or dragged. */
    private static final double HANDLE = 0.12;
    private static final int HANDLE_COLOUR = 0xFF7FD4FF, HANDLE_PICKED_COLOUR = 0xFFFF8A3D;

    /**
     * Build view: posts, links along their curves (with a mark toward their end and a bend handle at the middle), the
     * selected and picked points, and the ghost.
     */
    private static void buildView(PoseStack.Pose pose, VertexConsumer buf, Vec3 cam) {
        java.util.List<BuildView.Segment> segs = BuildView.segments();
        int hot = BuildView.dragging() >= 0 ? BuildView.dragging() : BuildView.pickedHandle();
        for (int i = 0; i < segs.size(); i++) {
            java.util.List<V3> ridge = segs.get(i).ridge();
            V3 h = segs.get(i).handle();
            // Far links are thinner than a pixel: left out (a big course's are most of this view's work each frame).
            // The one picked or dragged always shows.
            if (i != hot && !nearCamera(cam, ridge)) continue;
            for (int k = 0; k + 1 < ridge.size(); k++) {
                if (near(cam, ridge.get(k)) || near(cam, ridge.get(k + 1))) line(pose, buf, cam, ridge.get(k), ridge.get(k + 1), LINK_COLOUR);
            }
            V3 mark = ridge.get((int) Math.round(DIRECTION_MARK * (ridge.size() - 1)));
            cube(pose, buf, cam, mark.x, mark.y, mark.z, BAR * 2, LINK_COLOUR);
            int colour = i == hot ? HANDLE_PICKED_COLOUR : HANDLE_COLOUR;
            cube(pose, buf, cam, h.x, h.y, h.z, HANDLE, colour);
            if (i == hot) outline(pose, buf, cam, h.x - HANDLE * 2, h.y - HANDLE * 2, h.z - HANDLE * 2, h.x + HANDLE * 2, h.y + HANDLE * 2, h.z + HANDLE * 2, colour);
        }
        for (BuildView.Point p : BuildView.points()) cube(pose, buf, cam, p.at().x, p.at().y, p.at().z, POST, OPAQUE | p.color());
        BuildView.Point sel = BuildView.selected();
        if (sel != null) {
            outline(pose, buf, cam, sel.at().x - SELECTED_OUTLINE, sel.at().y - SELECTED_OUTLINE, sel.at().z - SELECTED_OUTLINE,
                sel.at().x + SELECTED_OUTLINE, sel.at().y + SELECTED_OUTLINE, sel.at().z + SELECTED_OUTLINE, SELECTED_COLOUR);
        }
        BuildView.Point picked = BuildView.picked();
        if (picked != null) {
            outline(pose, buf, cam, picked.at().x - POST * 2, picked.at().y - POST * 2, picked.at().z - POST * 2,
                picked.at().x + POST * 2, picked.at().y + POST * 2, picked.at().z + POST * 2, PICKED_COLOUR);
        }
        // Zones: resets' boxes too (timer zones' are always drawn), each with its marker and a facing mark.
        BuildView.ZoneMark hotZone = BuildView.pickedZone();
        for (BuildView.ZoneMark m : BuildView.zoneMarks()) {
            Zone z = m.zone();
            int colour = zoneColour(z);
            if (z.kind() == Zone.Kind.TELEPORT) outline(pose, buf, cam, z.minX(), z.minY(), z.minZ(), z.maxX(), z.maxY(), z.maxZ(), colour);
            V3 at = m.at();
            boolean onIt = hotZone != null && hotZone.zone() == z;
            cube(pose, buf, cam, at.x, at.y, at.z, ZONE_MARKER, onIt ? PICKED_COLOUR : colour);
            if (onIt) outline(pose, buf, cam, at.x - ZONE_MARKER * 2, at.y - ZONE_MARKER * 2, at.z - ZONE_MARKER * 2, at.x + ZONE_MARKER * 2,
                at.y + ZONE_MARKER * 2, at.z + ZONE_MARKER * 2, PICKED_COLOUR);
            if (z.kind() != Zone.Kind.TELEPORT) {
                double yaw = Math.toRadians(z.yaw());
                line(pose, buf, cam, at, at.add(new V3(-Math.sin(yaw) * FACING_MARK, 0, Math.cos(yaw) * FACING_MARK)), colour);
            }
        }
        net.martipops.surf.core.gen.Placement.Target ghost = BuildView.ghost();
        if (ghost != null) {
            V3 g = ghost.at();
            if (BuildView.holdingScaffold() && !BuildView.holdingZoneItem()) {
                double bx = Math.floor(g.x), by = Math.floor(g.y), bz = Math.floor(g.z);
                outline(pose, buf, cam, bx, by, bz, bx + 1, by + 1, bz + 1, GHOST_COLOUR);
                return;
            }
            if (BuildView.holdingZoneItem()) {
                double[] b = net.martipops.surf.server.ZoneBlocks.box(g.x, g.y, g.z);
                outline(pose, buf, cam, b[0], b[1], b[2], b[3], b[4], b[5], GHOST_COLOUR);
            }
            outline(pose, buf, cam, g.x - GHOST, g.y - GHOST, g.z - GHOST, g.x + GHOST, g.y + GHOST, g.z + GHOST, GHOST_COLOUR);
            Minecraft mc = Minecraft.getInstance();
            if (sel != null && !BuildView.holdingZoneItem() && mc.player != null && !mc.player.isShiftKeyDown()) line(pose, buf, cam, sel.at(), g, GHOST_COLOUR);
        }
    }

    /**
     * Links (their lines, direction marks and bend handles) farther than this from the camera aren't drawn (blocks):
     * a link is 2 BAR wide, under a pixel well before this.
     */
    private static final double LINK_DRAW = 96;

    private static boolean near(Vec3 cam, V3 p) {
        double dx = p.x - cam.x, dy = p.y - cam.y, dz = p.z - cam.z;
        return dx * dx + dy * dy + dz * dz <= LINK_DRAW * LINK_DRAW;
    }

    /** Whether any of a link's ridge comes within LINK_DRAW (its points' box, grown by LINK_DRAW, holds the camera). */
    private static boolean nearCamera(Vec3 cam, java.util.List<V3> ridge) {
        double x0 = Double.MAX_VALUE, y0 = x0, z0 = x0, x1 = -x0, y1 = x1, z1 = x1;
        for (V3 p : ridge) {
            x0 = Math.min(x0, p.x); y0 = Math.min(y0, p.y); z0 = Math.min(z0, p.z);
            x1 = Math.max(x1, p.x); y1 = Math.max(y1, p.y); z1 = Math.max(z1, p.z);
        }
        return cam.x >= x0 - LINK_DRAW && cam.x <= x1 + LINK_DRAW && cam.y >= y0 - LINK_DRAW && cam.y <= y1 + LINK_DRAW
            && cam.z >= z0 - LINK_DRAW && cam.z <= z1 + LINK_DRAW;
    }

    /** A zone's colour: start green, finish red, checkpoint gold, reset purple. */
    private static int zoneColour(Zone z) {
        return switch (z.kind()) {
            case START -> START_COLOUR;
            case END -> END_COLOUR;
            case CHECKPOINT -> CHECKPOINT_COLOUR;
            default -> RESET_COLOUR;
        };
    }

    /** A zone marker's half size, and how long its facing mark is (blocks). */
    private static final double ZONE_MARKER = 0.15, FACING_MARK = 1.5;
    private static final int RESET_COLOUR = 0xFFB060FF;

    /** Edge thickness (half, blocks) of the placement preview: the map's bounds, and its brushes. */
    private static final double PREVIEW_BOUNDS_EDGE = 0.25, PREVIEW_BRUSH_EDGE = 0.08;
    /** The preview's spawn marker. */
    private static final int PREVIEW_SPAWN_COLOUR = 0xFFFFFFFF;

    /** A map placement preview: its bounds, its spawn and its largest brushes, as outlines. */
    private static void preview(PoseStack.Pose pose, VertexConsumer buf, Vec3 cam, net.martipops.surf.net.SurfNet.Preview p) {
        float[] b = p.boxes();
        int colour = p.clear() ? SurfClient.PREVIEW_CLEAR : SurfClient.PREVIEW_BLOCKED;
        int n = b.length / net.martipops.surf.net.SurfNet.BOX_FLOATS;
        for (int i = 0; i < n; i++) {
            int k = i * net.martipops.surf.net.SurfNet.BOX_FLOATS;
            double x0 = p.x() + b[k], y0 = p.y() + b[k + 1], z0 = p.z() + b[k + 2];
            double x1 = p.x() + b[k + 3], y1 = p.y() + b[k + 4], z1 = p.z() + b[k + 5];
            if (i == 1) box(pose, buf, cam, x0, y0, z0, x1, y1, z1, PREVIEW_SPAWN_COLOUR);
            else thickOutline(pose, buf, cam, x0, y0, z0, x1, y1, z1, i == 0 ? PREVIEW_BOUNDS_EDGE : PREVIEW_BRUSH_EDGE, colour);
        }
    }

    /** The twelve edges of a box, each a bar t blocks thick either side. */
    private static void thickOutline(PoseStack.Pose pose, VertexConsumer buf, Vec3 cam, double x0, double y0, double z0,
                                     double x1, double y1, double z1, double t, int argb) {
        for (double y : new double[] {y0, y1}) {
            for (double z : new double[] {z0, z1}) box(pose, buf, cam, x0 - t, y - t, z - t, x1 + t, y + t, z + t, argb);
            for (double x : new double[] {x0, x1}) box(pose, buf, cam, x - t, y - t, z0 - t, x + t, y + t, z1 + t, argb);
        }
        for (double x : new double[] {x0, x1}) {
            for (double z : new double[] {z0, z1}) box(pose, buf, cam, x - t, y0 - t, z - t, x + t, y1 + t, z + t, argb);
        }
    }

    /** The twelve edges of a box. */
    static void outline(PoseStack.Pose pose, VertexConsumer buf, Vec3 cam, double x0, double y0, double z0, double x1, double y1, double z1, int argb) {
        for (double y : new double[] {y0, y1}) {
            bar(pose, buf, cam, x0, y, z0, x1, y, z0, argb);
            bar(pose, buf, cam, x0, y, z1, x1, y, z1, argb);
            bar(pose, buf, cam, x0, y, z0, x0, y, z1, argb);
            bar(pose, buf, cam, x1, y, z0, x1, y, z1, argb);
        }
        for (double x : new double[] {x0, x1}) {
            for (double z : new double[] {z0, z1}) bar(pose, buf, cam, x, y0, z, x, y1, z, argb);
        }
    }

    /** A thin box along a segment (axis-aligned bounds of it, thickened). */
    private static void bar(PoseStack.Pose pose, VertexConsumer buf, Vec3 cam, double x0, double y0, double z0, double x1, double y1, double z1, int argb) {
        if (x0 == x1 || y0 == y1 || z0 == z1) {
            box(pose, buf, cam, Math.min(x0, x1) - BAR, Math.min(y0, y1) - BAR, Math.min(z0, z1) - BAR,
                Math.max(x0, x1) + BAR, Math.max(y0, y1) + BAR, Math.max(z0, z1) + BAR, argb);
            return;
        }
        // A diagonal: a row of small cubes.
        double len = Math.sqrt((x1 - x0) * (x1 - x0) + (y1 - y0) * (y1 - y0) + (z1 - z0) * (z1 - z0));
        int n = (int) Math.ceil(len / 0.25);
        for (int i = 0; i <= n; i++) {
            double t = i / (double) n;
            cube(pose, buf, cam, x0 + (x1 - x0) * t, y0 + (y1 - y0) * t, z0 + (z1 - z0) * t, BAR, argb);
        }
    }

    static void cube(PoseStack.Pose pose, VertexConsumer buf, Vec3 cam, double x, double y, double z, double r, int argb) {
        box(pose, buf, cam, x - r, y - r, z - r, x + r, y + r, z + r, argb);
    }

    private static void box(PoseStack.Pose pose, VertexConsumer buf, Vec3 cam, double x0, double y0, double z0, double x1, double y1, double z1, int argb) {
        float a = (float) (x0 - cam.x), b = (float) (y0 - cam.y), c = (float) (z0 - cam.z);
        float d = (float) (x1 - cam.x), e = (float) (y1 - cam.y), f = (float) (z1 - cam.z);
        quad(pose, buf, argb, 0, 1, 0, a, e, c, a, e, f, d, e, f, d, e, c);
        quad(pose, buf, argb, 0, -1, 0, a, b, c, d, b, c, d, b, f, a, b, f);
        quad(pose, buf, argb, 0, 0, -1, a, b, c, a, e, c, d, e, c, d, b, c);
        quad(pose, buf, argb, 0, 0, 1, a, b, f, d, b, f, d, e, f, a, e, f);
        quad(pose, buf, argb, -1, 0, 0, a, b, c, a, b, f, a, e, f, a, e, c);
        quad(pose, buf, argb, 1, 0, 0, d, b, c, d, e, c, d, e, f, d, b, f);
    }

    private static void quad(PoseStack.Pose pose, VertexConsumer buf, int argb, float nx, float ny, float nz, float... v) {
        for (int i = 0; i < 4; i++) {
            buf.addVertex(pose, v[i * 3], v[i * 3 + 1], v[i * 3 + 2]).setColor(argb).setUv(0.5f, 0.5f)
                .setOverlay(OverlayTexture.NO_OVERLAY).setLight(LightCoordsUtil.FULL_BRIGHT).setNormal(pose, nx, ny, nz);
        }
    }
}
