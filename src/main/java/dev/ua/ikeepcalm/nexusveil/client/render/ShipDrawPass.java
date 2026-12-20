package dev.ua.ikeepcalm.nexusveil.client.render;

import com.mojang.renderpearl.api.pipeline.IndexType;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import dev.ua.ikeepcalm.nexusveil.client.NvLog;
import dev.ua.ikeepcalm.nexusveil.client.net.NvNetworking;
import dev.ua.ikeepcalm.nexusveil.client.ship.ClientFleet;
import dev.ua.ikeepcalm.nexusveil.client.ship.ClientShip;
import dev.ua.ikeepcalm.nexusveil.core.math.Vec3d;
import dev.ua.ikeepcalm.nexusveil.core.physics.ShipPose;
import dev.ua.ikeepcalm.nexusveil.core.render.ShipDrawTransform;
import lombok.Data;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelSubmitContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.DynamicGpuData;
import net.minecraft.client.renderer.DynamicGpuDataStorageMapped;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.oit.OitStage;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

public class ShipDrawPass {

    private static final int SECTION_CAPACITY = 64;

    // Our own, never DynamicGpuData.writeChunkSections: that closes the instanced buffer vanilla's indirect terrain draw
    // is still reading, and the game crashes on its next layer. Sodium does not use that buffer, so it hid this.
    private static DynamicGpuDataStorageMapped<DynamicGpuData.ChunkSectionInfo> sectionData;
    private static boolean broken;
    private static CameraRenderState camera;
    private static long frames;
    private static long hookedAt = -1;
    private static int piecesLastFrame;
    private static int batchesLastFrame;

    // Proof, not intent: true only while the terrain hook is actually being reached. A renderer that bypasses it
    // (another terrain mod, a future vanilla) leaves this false, so no hull is announced and the server keeps its rig.
    public static boolean usable() {
        return !broken && hookedAt >= 0 && frames - hookedAt <= 2;
    }

    public static int piecesLastFrame() {
        return piecesLastFrame;
    }

    public static int batchesLastFrame() {
        return batchesLastFrame;
    }

    // Before the frame's first pass opens: the buffers may not be turned over while one is.
    public static void beginFrame(LevelSubmitContext context) {
        if (sectionData != null) {
            sectionData.endFrame();
        }
    }

    // The camera of the frame about to draw terrain; read by the draw, which vanilla's own pass calls into.
    public static void frame(CameraRenderState camera) {
        ShipDrawPass.camera = camera;
        frames++;
        piecesLastFrame = 0;
        batchesLastFrame = 0;
    }

    // Called right after the terrain renderer's renderGroup, inside its open pass (LevelRendererTerrainMixin): 26.3
    // refuses a second pass while one is open. Samplers are bound here because Sodium's draw leaves its own bound.
    // The pipeline flags are the ones vanilla drew its own terrain with, so the variant compiled is one it already has.
    public static void draw(ChunkSectionLayer[] layers, RenderPass pass, GpuSampler sampler, GpuTextureView atlas,
                            @Nullable GpuBufferSlice vanillaTerrain, Flags flags) {
        hookedAt = frames;
        if (broken || camera == null || ClientFleet.size() == 0 || Shaders.active()) {
            return;
        }
        try {
            pass.setUniform("Sampler0", atlas, sampler);
            pass.setUniform("Sampler2", Minecraft.getInstance().gameRenderer.lightmap(),
                    RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR));
            render(layers, pass, atlas, flags);
        } catch (RuntimeException | LinkageError e) {
            // Standing down stops a stack trace per frame and makes the server put its own rig back.
            broken = true;
            NvLog.LOG.error("Hull rendering failed; handing the ships back to the server", e);
            NvNetworking.stand("renderer threw: " + e);
        } finally {
            // Whatever draws next in this pass reads the terrain transform vanilla set, not a hull's. Sodium has none.
            if (vanillaTerrain != null) {
                pass.setUniform("TerrainUniform", vanillaTerrain);
            }
        }
    }

    // oitStage is null outside improved transparency, and one of its three stages inside it.
    @Data
    public static class Flags {
        private final boolean improvedFog;
        private final boolean cloudsInFog;
        private final boolean wireframe;
        private final @Nullable OitStage oitStage;
        private final boolean waterMask;
    }

    private static void render(ChunkSectionLayer[] layers, RenderPass pass, GpuTextureView atlas, Flags flags) {
        CameraRenderState camera = ShipDrawPass.camera;
        List<Section> sections = collect(camera, layers);
        if (sections.isEmpty()) {
            return;
        }

        // The hull's transform rides in TerrainUniform's ModelViewMat, written once per section. ChunkPosition is
        // the camera block, so terrain.vsh's (ChunkPosition - CameraBlockPos) is zero and the matrix is all of it.
        // BufferStartOffsets is where this section's faces and baked quads start in its hull's texel buffer.
        DynamicGpuData data = RenderSystem.getDynamicUniforms();
        DynamicGpuData.ChunkSectionInfo[] infos = new DynamicGpuData.ChunkSectionInfo[sections.size()];
        GpuBufferSlice[] terrain = new GpuBufferSlice[sections.size()];
        int maxIndices = 0;
        for (int i = 0; i < sections.size(); i++) {
            ShipGpu.Piece piece = sections.get(i).getPiece();
            infos[i] = new DynamicGpuData.ChunkSectionInfo(
                    camera.blockPos.getX(), camera.blockPos.getY(), camera.blockPos.getZ(), 1.0f,
                    piece.getFaceStart(), piece.getBakedStart());
            terrain[i] = data.writeTerrainTransform(sections.get(i).getModelView(), atlas.getWidth(0), atlas.getHeight(0));
            maxIndices = Math.max(maxIndices, piece.getIndexCount());
        }
        if (sectionData == null) {
            sectionData = new DynamicGpuDataStorageMapped<>("NexusVeil hull sections", DynamicGpuData.CHUNK_SECTION_UBO_SIZE,
                    GpuBuffer.USAGE_UNIFORM, SECTION_CAPACITY);
        }
        GpuBufferSlice[] slices = sectionData.writeData(infos);

        RenderSystem.AutoStorageIndexBuffer shared = RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS);
        GpuBuffer indices = shared.getBuffer(maxIndices);
        IndexType indexType = shared.type();

        for (ChunkSectionLayer layer : layers) {
            // Never the multidraw pipeline: it reads ChunkPosition from a vertex buffer we do not have.
            pass.setPipeline(RenderSystem.getCompiledPipeline(layer.pipeline(false, flags.isImprovedFog(),
                    flags.isCloudsInFog(), flags.isWireframe(), flags.getOitStage(), flags.isWaterMask()), pass.activeSubpass()));
            pass.setIndexBuffer(indices, indexType);
            GpuBuffer bound = null;
            List<RenderPass.Draw<GpuBufferSlice[][]>> draws = new ArrayList<>();
            for (int i = 0; i < sections.size(); i++) {
                Section section = sections.get(i);
                if (section.getLayer() != layer) {
                    continue;
                }
                // One texel buffer per hull, bound whole: flush the batch whenever the next section is another hull's.
                if (section.getVertices() != bound) {
                    flush(pass, draws, slices, terrain);
                    bound = section.getVertices();
                    pass.setUniform("TerrainVertexBuffer", bound);
                }
                int slot = i;
                draws.add(new RenderPass.Draw<>(0, section.getPiece().getIndexCount(), 0,
                        (uniforms, uploader) -> {
                            uploader.setUniform("ChunkSection", uniforms[0][slot]);
                            uploader.setUniform("TerrainUniform", uniforms[1][slot]);
                        }));
            }
            flush(pass, draws, slices, terrain);
        }
    }

    private static void flush(RenderPass pass, List<RenderPass.Draw<GpuBufferSlice[][]>> draws,
                              GpuBufferSlice[] slices, GpuBufferSlice[] terrain) {
        if (draws.isEmpty()) {
            return;
        }
        // Both must be named as per-draw uniforms or the pass refuses the draw.
        pass.drawMultipleIndexed(draws, List.of("ChunkSection", "TerrainUniform"), new GpuBufferSlice[][]{slices, terrain});
        piecesLastFrame += draws.size();
        batchesLastFrame++;
        draws.clear();
    }

    @Data
    private static class Section {
        private final ChunkSectionLayer layer;
        private final GpuBuffer vertices;
        private final ShipGpu.Piece piece;
        private final Matrix4f modelView;
    }

    private static List<Section> collect(CameraRenderState camera, ChunkSectionLayer[] layers) {
        List<Section> sections = new ArrayList<>();
        Matrix4fc view = camera.viewRotationMatrix;
        Vec3d cameraWorld = new Vec3d(camera.pos.x, camera.pos.y, camera.pos.z);

        float partialTick = Minecraft.getInstance().getDeltaTracker().getGameTimeDeltaPartialTick(true);
        for (ClientShip ship : ClientFleet.all()) {
            ShipRenderer.Built built = ShipRenderer.built(ship.handle());
            if (built == null || built.getGpu().isEmpty()) {
                continue;
            }
            ShipPose pose = ship.renderPose(partialTick);
            Matrix4f rotation = ShipDrawTransform.hullRotation(pose);
            Vector3f origin = ShipDrawTransform.pivotedOrigin(pose.getTransform(), rotation, pose.getRollCentre());

            for (ChunkSectionLayer layer : layers) {
                for (ShipGpu.Piece piece : built.getGpu().pieces(layer)) {
                    Matrix4f model = ShipDrawTransform.sectionModel(rotation, origin,
                            new Vec3d(piece.getLocalX(), piece.getLocalY(), piece.getLocalZ()),
                            cameraWorld, camera.blockPos.getX(), camera.blockPos.getY(), camera.blockPos.getZ());
                    // Fresh matrix per section: the terrain transform is compared by value against the last one written.
                    sections.add(new Section(layer, built.getGpu().buffer(), piece, new Matrix4f(view).mul(model)));
                }
            }
        }
        return sections;
    }
}
