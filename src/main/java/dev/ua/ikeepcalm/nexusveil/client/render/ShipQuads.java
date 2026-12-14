package dev.ua.ikeepcalm.nexusveil.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.SectionBufferBuilder;
import it.unimi.dsi.fastutil.floats.FloatArrayList;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import net.minecraft.client.model.geom.builders.UVPair;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.texture.OverlayTexture;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.EnumMap;
import java.util.Map;

// A CPU copy of the hull mesh in hull-local coordinates, so it can be fed through a vertex consumer that Iris captures.
public class ShipQuads {

    private static class Layer {
        private final FloatArrayList positions = new FloatArrayList();
        private final FloatArrayList uvs = new FloatArrayList();
        private final FloatArrayList normals = new FloatArrayList();
        private final IntArrayList colours = new IntArrayList();
        private final IntArrayList lights = new IntArrayList();
    }

    private final Map<ChunkSectionLayer, Layer> layers = new EnumMap<>(ChunkSectionLayer.class);

    public static ShipQuads of(ShipMesh mesh) {
        ShipQuads quads = new ShipQuads();
        for (ShipMesh.Section section : mesh.sections()) {
            section.getLayers().forEach((layer, data) -> quads.read(section, layer, data));
        }
        return quads;
    }

    public Iterable<ChunkSectionLayer> layers() {
        return this.layers.keySet();
    }

    // Decodes what terrain.vsh decodes (26.4): a 32-byte record per face, then a 128-byte baked quad per distinct quad.
    // A face holds its block's position within the section, RGB, a brightness and a light value per corner, and the
    // index of its baked quad, which holds each corner's offset within the block and its UV.
    private void read(ShipMesh.Section section, ChunkSectionLayer layer, ShipMesh.Layer data) {
        int faces = data.getFaceCount();
        if (faces == 0) {
            return;
        }
        ByteBuffer buffer = data.getData().duplicate().order(ByteOrder.nativeOrder());
        int base = buffer.position();
        int faceSize = layer.vertexBufferFaceSize();
        int bakedSize = layer.vertexBufferBakedFaceSize();
        int cornerSize = bakedSize / 4;
        int bakedBase = base + faces * faceSize;
        Layer out = this.layers.computeIfAbsent(layer, ignored -> new Layer());
        for (int face = 0; face < faces; face++) {
            int at = base + face * faceSize;
            float blockX = SectionBufferBuilder.unpackPositionChannel(buffer.get(at));
            float blockY = SectionBufferBuilder.unpackPositionChannel(buffer.get(at + 1));
            float blockZ = SectionBufferBuilder.unpackPositionChannel(buffer.get(at + 2));
            int r = buffer.get(at + 5) & 0xFF;
            int g = buffer.get(at + 6) & 0xFF;
            int b = buffer.get(at + 7) & 0xFF;
            long lights = buffer.getLong(at + 12);
            int baked = bakedBase + buffer.getInt(at + 20) * bakedSize;
            int first = out.colours.size();
            for (int corner = 0; corner < 4; corner++) {
                int c = baked + corner * cornerSize;
                out.positions.add(blockX + buffer.getFloat(c) + section.getLocalX());
                out.positions.add(blockY + buffer.getFloat(c + 4) + section.getLocalY());
                out.positions.add(blockZ + buffer.getFloat(c + 8) + section.getLocalZ());
                long uv = buffer.getLong(c + 12);
                out.uvs.add(UVPair.unpackU(uv));
                out.uvs.add(UVPair.unpackV(uv));
                int brightness = buffer.get(at + 8 + corner) & 0xFF;
                out.colours.add(0xFF000000 | (b * brightness / 255) << 16 | (g * brightness / 255) << 8 | r * brightness / 255);
                int light = (int) (lights >>> (16 * corner)) & 0xFFFF;
                out.lights.add((light & 0xFF) | (light >>> 8 & 0xFF) << 16);
            }
            normal(out, first);
        }
    }

    private static void normal(Layer layer, int first) {
        float[] p = layer.positions.elements();
        int a = first * 3;
        float ux = p[a + 3] - p[a], uy = p[a + 4] - p[a + 1], uz = p[a + 5] - p[a + 2];
        float vx = p[a + 6] - p[a], vy = p[a + 7] - p[a + 1], vz = p[a + 8] - p[a + 2];
        float nx = uy * vz - uz * vy, ny = uz * vx - ux * vz, nz = ux * vy - uy * vx;
        float length = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
        if (length < 1.0e-6f) {
            nx = 0f;
            ny = 1f;
            nz = 0f;
            length = 1f;
        }
        layer.normals.add(nx / length);
        layer.normals.add(ny / length);
        layer.normals.add(nz / length);
    }

    // The mesh stores RGBA bytes in memory order, which reads back little-endian as ABGR.
    public void emit(ChunkSectionLayer which, PoseStack.Pose pose, VertexConsumer consumer) {
        Layer layer = this.layers.get(which);
        if (layer == null) {
            return;
        }
        float[] p = layer.positions.elements();
        float[] t = layer.uvs.elements();
        float[] n = layer.normals.elements();
        int[] c = layer.colours.elements();
        int[] l = layer.lights.elements();
        int vertices = layer.colours.size();
        for (int i = 0; i < vertices; i++) {
            int quad = i / 4 * 3;
            int rgba = c[i];
            consumer.addVertex(pose, p[i * 3], p[i * 3 + 1], p[i * 3 + 2])
                    .setColor(rgba & 0xFF, (rgba >> 8) & 0xFF, (rgba >> 16) & 0xFF, (rgba >>> 24) & 0xFF)
                    .setUv(t[i * 2], t[i * 2 + 1])
                    .setOverlay(OverlayTexture.NO_OVERLAY)
                    .setLight(l[i])
                    .setNormal(pose, n[quad], n[quad + 1], n[quad + 2]);
        }
    }
}
