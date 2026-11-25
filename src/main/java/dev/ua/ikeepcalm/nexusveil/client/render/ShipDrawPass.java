package dev.ua.ikeepcalm.nexusveil.client.render;

import com.mojang.renderpearl.api.pipeline.IndexType;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import dev.ua.ikeepcalm.nexusveil.client.NvLog;
import dev.ua.ikeepcalm.nexusveil.client.net.NvNetworking;
import dev.ua.ikeepcalm.nexusveil.client.ship.ClientFleet;
import dev.ua.ikeepcalm.nexusveil.client.ship.ClientShip;
import dev.ua.ikeepcalm.nexusveil.core.math.Vec3d;
import dev.ua.ikeepcalm.nexusveil.core.physics.ShipPose;
import dev.ua.ikeepcalm.nexusveil.core.render.ShipDrawTransform;
import lombok.Data;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.DynamicGpuData;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

public class ShipDrawPass {

    private static boolean broken;
    private static CameraRenderState camera;
    private static int piecesLastFrame;
    private static int batchesLastFrame;

    public static boolean usable() {
        return !broken;
    }

    public static int piecesLastFrame() {
        return piecesLastFrame;
    }

    public static int batchesLastFrame() {
        return batchesLastFrame;
    }

    // The camera of the frame about to draw terrain; read by the draw, which vanilla's own pass calls into.
    public static void frame(CameraRenderState camera) {
        ShipDrawPass.camera = camera;
        piecesLastFrame = 0;
        batchesLastFrame = 0;
    }

    // Called from inside vanilla's terrain pass (ChunkSectionsToRenderMixin): 26.3 refuses a second pass while
    // one is open, so the hull is drawn in vanilla's, with its sampler, atlas, lightmap and pipeline override.
    public static void draw(ChunkSectionLayer[] layers, RenderPass pass, @Nullable RenderPipeline override,
                            GpuTextureView atlas, GpuBufferSlice vanillaTerrain) {
        if (broken || camera == null || ClientFleet.size() == 0 || Shaders.active()) {
            return;
        }
        try {
            render(layers, pass, override, atlas);
        } catch (RuntimeException | LinkageError e) {
            // Standing down stops a stack trace per frame and makes the server put its own rig back.
            broken = true;
            NvLog.LOG.error("Hull rendering failed; handing the ships back to the server", e);
            NvNetworking.stand("renderer threw: " + e);
        } finally {
            // Whatever vanilla draws next in this pass reads the terrain transform it set, not a hull's.
            pass.setUniform("TerrainUniform", vanillaTerrain);
        }
    }

    private static void render(ChunkSectionLayer[] layers, RenderPass pass, @Nullable RenderPipeline override,
                               GpuTextureView atlas) {
        CameraRenderState camera = ShipDrawPass.camera;
        List<Section> sections = collect(camera, layers);
        if (sections.isEmpty()) {
            return;
        }

        // The hull's transform rides in TerrainUniform's ModelViewMat, written once per section. ChunkPosition is
        // the camera block, so terrain.vsh's (ChunkPosition - CameraBlockPos) is zero and the matrix is all of it.
        DynamicGpuData data = RenderSystem.getDynamicUniforms();
        DynamicGpuData.ChunkSectionInfo[] infos = new DynamicGpuData.ChunkSectionInfo[sections.size()];
        GpuBufferSlice[] terrain = new GpuBufferSlice[sections.size()];
        for (int i = 0; i < sections.size(); i++) {
            infos[i] = new DynamicGpuData.ChunkSectionInfo(
                    camera.blockPos.getX(), camera.blockPos.getY(), camera.blockPos.getZ(), 1.0f);
            terrain[i] = data.writeTerrainTransform(sections.get(i).getModelView(), atlas.getWidth(0), atlas.getHeight(0));
        }
        GpuBufferSlice[] slices = data.writeChunkSections(infos);

        int maxIndices = 0;
        for (Section section : sections) {
            maxIndices = Math.max(maxIndices, section.getPiece().getIndexCount());
        }
        RenderSystem.AutoStorageIndexBuffer shared = RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS);
        GpuBuffer indices = shared.getBuffer(maxIndices);
        IndexType indexType = shared.type();

        for (ChunkSectionLayer layer : layers) {
            List<RenderPass.Draw<GpuBufferSlice[][]>> draws = new ArrayList<>();
            for (int i = 0; i < sections.size(); i++) {
                Section section = sections.get(i);
                if (section.getLayer() != layer) {
                    continue;
                }
                int slot = i;
                draws.add(new RenderPass.Draw<>(0, section.getPiece().getVertices(), null, null,
                        0, section.getPiece().getIndexCount(), 0,
                        (uniforms, uploader) -> {
                            uploader.setUniform("ChunkSection", uniforms[0][slot]);
                            uploader.setUniform("TerrainUniform", uniforms[1][slot]);
                        }));
            }
            if (draws.isEmpty()) {
                continue;
            }
            // Never the multidraw pipeline: it reads ChunkPosition from a vertex buffer we do not have.
            pass.setPipeline(RenderSystem.getCompiledPipeline(override != null ? override : layer.pipeline(false)));
            // Both must be named as per-draw uniforms or the pass refuses the draw.
            pass.drawMultipleIndexed(draws, indices, indexType, List.of("ChunkSection", "TerrainUniform"),
                    new GpuBufferSlice[][]{slices, terrain});
            piecesLastFrame += draws.size();
            batchesLastFrame++;
        }
    }

    @Data
    private static class Section {
        private final ChunkSectionLayer layer;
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
                    sections.add(new Section(layer, piece, new Matrix4f(view).mul(model)));
                }
            }
        }
        return sections;
    }
}
