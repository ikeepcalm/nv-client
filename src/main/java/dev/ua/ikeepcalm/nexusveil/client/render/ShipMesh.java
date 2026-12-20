package dev.ua.ikeepcalm.nexusveil.client.render;

import com.mojang.blaze3d.vertex.MeshData;
import dev.ua.ikeepcalm.nexusveil.core.voxel.ShipLightField;
import dev.ua.ikeepcalm.nexusveil.core.voxel.VoxelModel;
import lombok.Data;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.core.Vec3i;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

public class ShipMesh {

    // Owned copies: a MeshData lives in the compiler's reused builder and goes invalid the moment it is reset.
    // Since 26.4 the bytes are not vertices: one packed record per face, then the table of baked quads those faces
    // index into, which terrain.vsh pulls from a texel buffer. faceCount is where the one ends and the other begins.
    @Data
    public static class Layer {
        private final ByteBuffer data;
        private final int faceCount;

        public int indexCount() {
            return this.faceCount * 6;
        }
    }

    @Data
    public static class Section {
        private final int localX;
        private final int localY;
        private final int localZ;
        private final Map<ChunkSectionLayer, Layer> layers;
        private final int quads;
    }

    // Kept for the next edit, which re-meshes only what differs from this. The anchor is kept with them, because block
    // variants are picked by position and a reused section has to agree with a rebuilt one.
    private final VoxelModel model;
    private final ShipLightField light;
    private final Vec3i anchor;
    private final List<Section> sections = new ArrayList<>();
    private int rebuilt;
    private int quads;
    private ShipQuads cpu;

    public ShipMesh(VoxelModel model, ShipLightField light, Vec3i anchor) {
        this.model = model;
        this.light = light;
        this.anchor = anchor;
    }

    public VoxelModel model() {
        return this.model;
    }

    public ShipLightField light() {
        return this.light;
    }

    public Vec3i anchor() {
        return this.anchor;
    }

    public int rebuilt() {
        return this.rebuilt;
    }

    public ShipQuads cpu() {
        return this.cpu;
    }

    public void cpu(ShipQuads cpu) {
        this.cpu = cpu;
    }

    public void add(int localX, int localY, int localZ, Map<ChunkSectionLayer, MeshData> rendered) {
        this.rebuilt++;
        Map<ChunkSectionLayer, Layer> layers = new EnumMap<>(ChunkSectionLayer.class);
        int count = 0;
        for (Map.Entry<ChunkSectionLayer, MeshData> entry : rendered.entrySet()) {
            MeshData.DrawState state = entry.getValue().drawState();
            ByteBuffer source = entry.getValue().vertexBuffer();
            if (state.indexCount() == 0 || !source.hasRemaining()) {
                continue;
            }
            ByteBuffer copy = ByteBuffer.allocateDirect(source.remaining()).order(ByteOrder.nativeOrder());
            copy.put(source.duplicate()).flip();
            layers.put(entry.getKey(), new Layer(copy, state.indexCount() / 6));
            count += state.indexCount() / 6;
        }
        if (layers.isEmpty()) {
            return;
        }
        keep(new Section(localX, localY, localZ, layers, count));
    }

    public void keep(Section section) {
        this.sections.add(section);
        this.quads += section.getQuads();
    }

    // Null for a section that meshed to nothing.
    public Section section(int localX, int localY, int localZ) {
        for (Section section : this.sections) {
            if (section.getLocalX() == localX && section.getLocalY() == localY && section.getLocalZ() == localZ) {
                return section;
            }
        }
        return null;
    }

    public List<Section> sections() {
        return this.sections;
    }

    public int sectionCount() {
        return this.sections.size();
    }

    public int quads() {
        return this.quads;
    }
}
