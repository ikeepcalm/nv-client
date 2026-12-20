package dev.ua.ikeepcalm.nexusveil.client.render;

import com.mojang.blaze3d.vertex.VertexSorting;
import dev.ua.ikeepcalm.nexusveil.core.math.Vec3d;
import dev.ua.ikeepcalm.nexusveil.core.voxel.ChangedSections;
import dev.ua.ikeepcalm.nexusveil.core.voxel.ShipLightField;
import dev.ua.ikeepcalm.nexusveil.core.voxel.VoxelModel;
import lombok.Data;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.SectionBufferBuilderPack;
import net.minecraft.client.renderer.chunk.RenderSectionRegion;
import net.minecraft.client.renderer.chunk.SectionCompiler;
import net.minecraft.client.renderer.chunk.SectionCopy;
import net.minecraft.core.SectionPos;
import net.minecraft.core.Vec3i;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class ShipMesher {

    private static final int SECTION = ChangedSections.SECTION;

    @Data
    private static class Task {
        private final int localX;
        private final int localY;
        private final int localZ;
        private final SectionPos at;
        private final SectionCopy[] neighbourhood;
    }

    @Data
    public static class Job {
        private final ClientLevel level;
        private final VoxelModel model;
        private final BlockState[] states;
        private final Vec3i anchor;
        private final ShipMesh previous;
        private final List<Task> tasks;
    }

    private final SectionBufferBuilderPack buffers = new SectionBufferBuilderPack();
    private SectionCompiler compiler;
    private LevelChunk air;

    // The compiler holds the block models it was made with, and a resource reload replaces them and the atlas.
    public void reset() {
        this.compiler = null;
    }

    // With a previous mesh of the same hull, only the sections an edit changed are compiled; pass null to build it all.
    public Job prepare(VoxelModel model, Vec3d worldOrigin, ShipMesh previous) {
        Minecraft client = Minecraft.getInstance();
        ClientLevel level = client.level;
        if (level == null) {
            return null;
        }
        if (this.compiler == null) {
            this.compiler = new SectionCompiler(
                    client.options.ambientOcclusion().get(),
                    false,
                    client.getModelManager().getBlockStateModelSet(),
                    client.getModelManager().getFluidStateModelSet(),
                    client.getBlockColors());
        }
        BlockState[] states = ShipBlockStates.resolve(model.palette());

        ShipMesh reusable = previous != null && previous.model().sameSize(model) ? previous : null;
        Vec3i anchor = reusable == null ? anchor(level, model, worldOrigin) : reusable.anchor();
        int anchorX = anchor.getX();
        int anchorY = anchor.getY();
        int anchorZ = anchor.getZ();

        Map<Long, LevelChunk> chunks = load(level, model, states, anchorX, anchorY, anchorZ);
        // One SectionCopy per section, not per neighbourhood: each duplicates a whole PalettedContainer.
        Map<Long, SectionCopy> copies = new HashMap<>();

        List<Task> tasks = new ArrayList<>();
        for (int sz = 0; sz < ChangedSections.count(model.sizeZ()); sz++) {
            for (int sy = 0; sy < ChangedSections.count(model.sizeY()); sy++) {
                for (int sx = 0; sx < ChangedSections.count(model.sizeX()); sx++) {
                    SectionPos at = SectionPos.of(
                            (anchorX >> 4) + sx, (anchorY >> 4) + sy, (anchorZ >> 4) + sz);
                    tasks.add(new Task(sx * SECTION, sy * SECTION, sz * SECTION, at,
                            neighbourhood(level, chunks, copies, at)));
                }
            }
        }
        return new Job(level, model, states, anchor, reusable, tasks);
    }

    // At the hull's real position so the sky lights it, and snapped down to a section boundary: an unaligned anchor
    // offsets the whole drawn hull by the remainder.
    private static Vec3i anchor(ClientLevel level, VoxelModel model, Vec3d worldOrigin) {
        int y = align(clampY(level, (int) Math.floor(worldOrigin.getY()), model.sizeY()));
        return new Vec3i(align((int) Math.floor(worldOrigin.getX())), y < level.getMinY() ? y + SECTION : y,
                align((int) Math.floor(worldOrigin.getZ())));
    }

    public ShipMesh compile(Job job) {
        VoxelModel model = job.getModel();
        ShipLightField light = lightField(model, job.getStates());
        ShipMesh previous = job.getPrevious();
        BitSet changed = previous == null ? null
                : ChangedSections.between(previous.model(), previous.light(), model, light);
        ShipMesh mesh = new ShipMesh(model, light, job.getAnchor());
        // Read once: a resource reload may null the field on the main thread while this runs.
        SectionCompiler compiler = this.compiler;
        for (Task task : job.getTasks()) {
            if (changed != null && !changed.get(ChangedSections.index(model, task.getLocalX() / SECTION,
                    task.getLocalY() / SECTION, task.getLocalZ() / SECTION))) {
                ShipMesh.Section kept = previous.section(task.getLocalX(), task.getLocalY(), task.getLocalZ());
                if (kept != null) {
                    mesh.keep(kept);
                }
                continue;
            }
            SectionCompiler.Results results = compiler.compile(
                    task.getAt(), region(job, task, light), VertexSorting.DISTANCE_TO_ORIGIN, this.buffers);
            try {
                mesh.add(task.getLocalX(), task.getLocalY(), task.getLocalZ(), results.renderedLayers);
            } finally {
                results.release();
            }
        }
        return mesh;
    }

    // Neighbours outside the hull must be real air sections: an absent one stops the outer planking faces drawing.
    private SectionCopy[] neighbourhood(ClientLevel level, Map<Long, LevelChunk> chunks,
                                        Map<Long, SectionCopy> copies, SectionPos centre) {
        SectionCopy[] sections = new SectionCopy[RenderSectionRegion.SIZE
                * RenderSectionRegion.SIZE * RenderSectionRegion.SIZE];
        int minX = centre.x() - RenderSectionRegion.RADIUS;
        int minY = centre.y() - RenderSectionRegion.RADIUS;
        int minZ = centre.z() - RenderSectionRegion.RADIUS;

        for (int z = 0; z < RenderSectionRegion.SIZE; z++) {
            for (int y = 0; y < RenderSectionRegion.SIZE; y++) {
                for (int x = 0; x < RenderSectionRegion.SIZE; x++) {
                    int secX = minX + x;
                    int secY = minY + y;
                    int secZ = minZ + z;
                    sections[RenderSectionRegion.index(minX, minY, minZ, secX, secY, secZ)] =
                            copies.computeIfAbsent(key(secX, secY, secZ),
                                    ignored -> copy(level, chunks, secX, secY, secZ));
                }
            }
        }
        return sections;
    }

    private static RenderSectionRegion region(Job job, Task task, ShipLightField light) {
        SectionPos centre = task.getAt();
        VoxelModel model = job.getModel();
        Vec3i anchor = job.getAnchor();
        return new ShipLitRegion(job.getLevel(), centre.x() - RenderSectionRegion.RADIUS,
                centre.y() - RenderSectionRegion.RADIUS, centre.z() - RenderSectionRegion.RADIUS,
                task.getNeighbourhood(), light, anchor.getX(), anchor.getY(), anchor.getZ(),
                model.sizeX(), model.sizeY(), model.sizeZ());
    }

    // Same rule as the server's ShipLighting, so both paths light a hull alike: stair and slab roofs count as opaque or daylight leaks into cabins.
    private static ShipLightField lightField(VoxelModel model, BlockState[] states) {
        int[] emission = new int[states.length];
        int[] opacity = new int[states.length];
        for (int id = 1; id < states.length; id++) {
            emission[id] = states[id].getLightEmission();
            opacity[id] = states[id].getBlock() instanceof SlabBlock || states[id].getBlock() instanceof StairBlock
                    ? 15 : states[id].getLightDampening();
        }
        return new ShipLightField(model, emission, opacity);
    }

    private SectionCopy copy(ClientLevel level, Map<Long, LevelChunk> chunks, int secX, int secY, int secZ) {
        LevelChunk chunk = chunks.get(ChunkPos.pack(secX, secZ));
        if (chunk == null) {
            if (this.air == null) {
                this.air = new LevelChunk(level, ChunkPos.ZERO);
            }
            chunk = this.air;
        }
        return new SectionCopy(chunk, sectionIndex(level, chunk, secY));
    }

    private static long key(int x, int y, int z) {
        return ((long) (x & 0x1FFFFF) << 42) | ((long) (y & 0x1FFFFF) << 21) | (z & 0x1FFFFF);
    }

    private static Map<Long, LevelChunk> load(ClientLevel level, VoxelModel model, BlockState[] states,
                                              int anchorX, int anchorY, int anchorZ) {
        Map<Long, LevelChunk> chunks = new HashMap<>();
        for (int z = 0; z < model.sizeZ(); z++) {
            for (int y = 0; y < model.sizeY(); y++) {
                for (int x = 0; x < model.sizeX(); x++) {
                    int id = model.paletteIndex(x, y, z);
                    if (id == 0) {
                        continue;
                    }
                    int worldX = anchorX + x;
                    int worldY = anchorY + y;
                    int worldZ = anchorZ + z;
                    LevelChunk chunk = chunks.computeIfAbsent(
                            ChunkPos.pack(worldX >> 4, worldZ >> 4),
                            key -> new LevelChunk(level, ChunkPos.unpack(key)));
                    LevelChunkSection section = chunk.getSection(
                            sectionIndex(level, chunk, worldY >> 4));
                    section.setBlockState(worldX & 15, worldY & 15, worldZ & 15, states[id], false);
                }
            }
        }
        return chunks;
    }

    private static int sectionIndex(ClientLevel level, LevelChunk chunk, int sectionY) {
        return Math.clamp(sectionY - level.getMinSectionY(), 0, chunk.getSections().length - 1);
    }

    // Headroom is the hull's own height only: Math.clamp throws when min passes max.
    private static int clampY(ClientLevel level, int y, int modelHeight) {
        int min = level.getMinY();
        int max = level.getMaxY() - modelHeight;
        return max <= min ? min : Math.clamp(y, min, max);
    }

    private static int align(int value) {
        return (value >> 4) << 4;
    }
}
