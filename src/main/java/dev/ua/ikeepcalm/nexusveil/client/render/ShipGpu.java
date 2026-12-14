package dev.ua.ikeepcalm.nexusveil.client.render;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import dev.ua.ikeepcalm.nexusveil.client.NvLog;
import lombok.Data;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

// One texel buffer per hull, every section and layer in it. terrain.vsh pulls faces out of TerrainVertexBuffer, and a
// texel buffer is bound whole or not at all, so a buffer per section would mean a rebind per draw.
public class ShipGpu implements AutoCloseable {

    // Offsets are in texels of BindGroupLayouts.TERRAIN_VERTEX_TEXEL_FORMAT, which is what ChunkSection's
    // BufferStartOffsets counts in.
    @Data
    public static class Piece {
        private final int localX;
        private final int localY;
        private final int localZ;
        private final int faceStart;
        private final int bakedStart;
        private final int indexCount;
    }

    private final Map<ChunkSectionLayer, List<Piece>> byLayer = new EnumMap<>(ChunkSectionLayer.class);
    private GpuBuffer buffer;
    private int maxIndexCount;
    private long bytes;

    public static ShipGpu upload(ShipMesh mesh, String name) {
        ShipGpu gpu = new ShipGpu();
        int texel = BindGroupLayouts.TERRAIN_VERTEX_TEXEL_FORMAT.blockSize();
        long total = 0;
        for (ShipMesh.Section section : mesh.sections()) {
            for (ShipMesh.Layer layer : section.getLayers().values()) {
                total += layer.getData().remaining();
            }
        }
        if (total == 0) {
            return gpu;
        }
        ByteBuffer packed = ByteBuffer.allocateDirect(Math.toIntExact(total)).order(ByteOrder.nativeOrder());
        for (ShipMesh.Section section : mesh.sections()) {
            section.getLayers().forEach((layer, data) -> gpu.add(packed, texel, section, layer, data));
        }
        packed.flip();
        gpu.buffer = RenderSystem.getDevice().createBuffer(() -> name,
                GpuBuffer.USAGE_UNIFORM_TEXEL_BUFFER | GpuBuffer.USAGE_COPY_DST, packed);
        gpu.bytes = total;
        return gpu;
    }

    // Face and baked sizes are multiples of the texel, which SectionRenderDispatcher asserts, so every start lands on one.
    private void add(ByteBuffer packed, int texel, ShipMesh.Section section, ChunkSectionLayer layer, ShipMesh.Layer data) {
        int start = packed.position();
        packed.put(data.getData().duplicate());
        int bakedAt = start + data.getFaceCount() * layer.vertexBufferFaceSize();
        this.byLayer.computeIfAbsent(layer, ignored -> new ArrayList<>()).add(new Piece(
                section.getLocalX(), section.getLocalY(), section.getLocalZ(),
                start / texel, bakedAt / texel, data.indexCount()));
        this.maxIndexCount = Math.max(this.maxIndexCount, data.indexCount());
    }

    public GpuBuffer buffer() {
        return this.buffer;
    }

    public List<Piece> pieces(ChunkSectionLayer layer) {
        return this.byLayer.getOrDefault(layer, List.of());
    }

    public boolean isEmpty() {
        return this.buffer == null || this.byLayer.isEmpty();
    }

    public int maxIndexCount() {
        return this.maxIndexCount;
    }

    public int pieceCount() {
        int count = 0;
        for (List<Piece> pieces : this.byLayer.values()) {
            count += pieces.size();
        }
        return count;
    }

    public long bytes() {
        return this.bytes;
    }

    @Override
    public void close() {
        if (this.buffer != null) {
            this.buffer.close();
            this.buffer = null;
        }
        this.byLayer.clear();
        this.maxIndexCount = 0;
        this.bytes = 0;
    }

    public static void closeQuietly(ShipGpu gpu) {
        if (gpu == null) {
            return;
        }
        try {
            gpu.close();
        } catch (RuntimeException e) {
            NvLog.LOG.warn("Could not release hull buffers: {}", e.getMessage());
        }
    }
}
