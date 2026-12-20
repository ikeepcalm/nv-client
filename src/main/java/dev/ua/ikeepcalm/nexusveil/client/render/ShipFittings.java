package dev.ua.ikeepcalm.nexusveil.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.ua.ikeepcalm.nexusveil.client.NvLog;
import dev.ua.ikeepcalm.nexusveil.client.ship.ClientFleet;
import dev.ua.ikeepcalm.nexusveil.client.ship.ClientShip;
import dev.ua.ikeepcalm.nexusveil.client.sound.ShipSounds;
import dev.ua.ikeepcalm.nexusveil.core.math.Vec3d;
import dev.ua.ikeepcalm.nexusveil.core.net.NvFittings;
import dev.ua.ikeepcalm.nexusveil.core.net.NvLid;
import dev.ua.ikeepcalm.nexusveil.core.physics.ShipPose;
import dev.ua.ikeepcalm.nexusveil.core.render.ShipDrawTransform;
import dev.ua.ikeepcalm.nexusveil.core.voxel.LocalPos;
import dev.ua.ikeepcalm.nexusveil.core.voxel.ShipLightField;
import dev.ua.ikeepcalm.nexusveil.core.voxel.VoxelModel;
import lombok.Data;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelSubmitContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.level.block.BarrelBlock;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.EnderChestBlock;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.EnderChestBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

// Chests, signs, banners and heads aboard. Their block models are empty, so the section mesh leaves a gap where each
// one stands; they are drawn by vanilla's own block entity renderers in the hull's frame.
public class ShipFittings {

    // Above any build height: a renderer that asks the world about its neighbours finds air, never somebody's house.
    private static final int OUT_OF_WORLD = 1024;

    @Data
    private static class Fitting {
        private final BlockEntity entity;
        private final int light;
    }

    @Data
    private static class Built {
        private final ShipMesh mesh;
        private final NvFittings details;
        private final Map<LocalPos, Fitting> fittings;
    }

    private static final Map<Integer, Built> HULLS = new HashMap<>();
    private static final Set<Object> FAILED = new HashSet<>();

    private ShipFittings() {
    }

    public static void forget(int handle) {
        HULLS.remove(handle);
    }

    public static void clear() {
        HULLS.clear();
    }

    public static int count() {
        return HULLS.values().stream().mapToInt(built -> built.getFittings().size()).sum();
    }

    public static void tick() {
        for (Built built : HULLS.values()) {
            for (Fitting fitting : built.getFittings().values()) {
                BlockEntity entity = fitting.getEntity();
                if (entity instanceof ChestBlockEntity chest) {
                    ChestBlockEntity.lidAnimateTick(chest.getLevel(), chest.getBlockPos(), chest.getBlockState(), chest);
                } else if (entity instanceof EnderChestBlockEntity chest) {
                    EnderChestBlockEntity.lidAnimateTick(chest.getLevel(), chest.getBlockPos(), chest.getBlockState(), chest);
                }
            }
        }
    }

    public static void lid(NvLid lid) {
        ClientShip ship = ClientFleet.byHandle(lid.getHandle());
        VoxelModel model = ship == null ? null : ship.model();
        LocalPos at = lid.getAt();
        if (model == null || !model.inBounds(at.getX(), at.getY(), at.getZ())) {
            return;
        }
        BlockState state = ship.blockStates()[model.paletteIndex(at.getX(), at.getY(), at.getZ())];
        String name = state.getBlock() instanceof EnderChestBlock ? "block.ender_chest"
                : state.getBlock() instanceof ChestBlock ? "block.chest"
                : state.getBlock() instanceof ShulkerBoxBlock ? "block.shulker_box"
                : state.getBlock() instanceof BarrelBlock ? "block.barrel" : null;
        if (name != null) {
            ShipSounds.at(ship, at, "minecraft:" + name + (lid.isOpen() ? ".open" : ".close"));
        }
        swing(lid.getHandle(), at, lid.isOpen());
        if (state.getBlock() instanceof ChestBlock && state.getValue(ChestBlock.TYPE) != ChestType.SINGLE) {
            var side = ChestBlock.getConnectedDirection(state);
            swing(lid.getHandle(), at.offset(side.getStepX(), side.getStepY(), side.getStepZ()), lid.isOpen());
        }
    }

    private static void swing(int handle, LocalPos at, boolean open) {
        Built built = HULLS.get(handle);
        Fitting fitting = built == null ? null : built.getFittings().get(at);
        if (fitting != null && (fitting.getEntity() instanceof ChestBlockEntity
                || fitting.getEntity() instanceof EnderChestBlockEntity)) {
            fitting.getEntity().triggerEvent(1, open ? 1 : 0);
        }
    }

    public static void draw(LevelSubmitContext context) {
        if (ClientFleet.size() == 0 || Minecraft.getInstance().level == null) {
            return;
        }
        float partial = Minecraft.getInstance().getDeltaTracker().getGameTimeDeltaPartialTick(true);
        for (ClientShip ship : ClientFleet.all()) {
            ShipRenderer.Built hull = ShipRenderer.built(ship.handle());
            if (hull == null || hull.getGpu().isEmpty() || hull.getMesh() == null) {
                continue;
            }
            Built built = HULLS.get(ship.handle());
            if (built == null || built.getMesh() != hull.getMesh() || built.getDetails() != ship.fittings()) {
                built = build(hull.getMesh(), ship.fittings());
                HULLS.put(ship.handle(), built);
            }
            if (!built.getFittings().isEmpty()) {
                draw(context, built, ship.renderPose(partial), partial);
            }
        }
    }

    private static void draw(LevelSubmitContext context, Built built, ShipPose pose, float partial) {
        CameraRenderState camera = context.levelState().cameraRenderState;
        Vec3d eye = pose.toLocal(new Vec3d(camera.pos.x, camera.pos.y, camera.pos.z));
        Vec3 localEye = new Vec3(eye.getX(), eye.getY() + OUT_OF_WORLD, eye.getZ());
        Matrix4f rotation = ShipDrawTransform.hullRotation(pose);
        Vector3f origin = ShipDrawTransform.pivotedOrigin(pose.getTransform(), rotation, pose.getRollCentre());
        for (Map.Entry<LocalPos, Fitting> entry : built.getFittings().entrySet()) {
            Fitting fitting = entry.getValue();
            Object kind = fitting.getEntity().getType();
            if (FAILED.contains(kind)) {
                continue;
            }
            // A stack of its own: a renderer that throws halfway would leave a shared one unbalanced.
            PoseStack stack = new PoseStack();
            stack.last().set(context.poseStack().last());
            stack.translate(origin.x - camera.pos.x, origin.y - camera.pos.y, origin.z - camera.pos.z);
            stack.mulPose(rotation);
            stack.translate(entry.getKey().getX(), entry.getKey().getY(), entry.getKey().getZ());
            try {
                submit(context, fitting, stack, camera, localEye, partial);
            } catch (RuntimeException | LinkageError e) {
                FAILED.add(kind);
                NvLog.LOG.error("{} cannot be drawn aboard a ship; leaving that kind out",
                        fitting.getEntity().getBlockState().getBlock(), e);
            }
        }
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void submit(LevelSubmitContext context, Fitting fitting, PoseStack stack, CameraRenderState camera,
                               Vec3 localEye, float partial) {
        BlockEntityRenderer renderer = renderer(fitting.getEntity());
        if (renderer == null || !renderer.shouldRender(fitting.getEntity(), localEye)) {
            return;
        }
        BlockEntityRenderState state = renderer.createRenderState();
        renderer.extractRenderState(fitting.getEntity(), state, partial, localEye, null);
        state.lightCoords = fitting.getLight();
        renderer.submit(state, stack, context.submitNodeCollector(), camera);
    }

    private static BlockEntityRenderer<?, ?> renderer(BlockEntity entity) {
        return Minecraft.getInstance().getBlockEntityRenderDispatcher().getRenderer(entity);
    }

    private static Built build(ShipMesh mesh, NvFittings details) {
        VoxelModel model = mesh.model();
        BlockState[] states = ShipBlockStates.resolve(model.palette());
        boolean[] fitted = new boolean[states.length];
        for (int id = 1; id < states.length; id++) {
            fitted[id] = states[id].hasBlockEntity();
        }
        Map<LocalPos, Fitting> fittings = new LinkedHashMap<>();
        for (int z = 0; z < model.sizeZ(); z++) {
            for (int y = 0; y < model.sizeY(); y++) {
                for (int x = 0; x < model.sizeX(); x++) {
                    int id = model.paletteIndex(x, y, z);
                    if (fitted[id]) {
                        LocalPos at = new LocalPos(x, y, z);
                        Fitting fitting = fit(mesh, at, states[id], details == null ? null : details.getTags().get(at));
                        if (fitting != null) {
                            fittings.put(at, fitting);
                        }
                    }
                }
            }
        }
        return new Built(mesh, details, fittings);
    }

    private static Fitting fit(ShipMesh mesh, LocalPos at, BlockState state, byte[] tag) {
        ClientLevel level = Minecraft.getInstance().level;
        BlockEntity entity = ((EntityBlock) state.getBlock()).newBlockEntity(
                new BlockPos(at.getX(), at.getY() + OUT_OF_WORLD, at.getZ()), state);
        BlockEntityRenderer<?, ?> renderer = entity == null ? null : renderer(entity);
        // Those drawn off screen are beacons, gateways and the like, which draw into the world around them.
        if (renderer == null || renderer.shouldRenderOffScreen()) {
            return null;
        }
        entity.setLevel(level);
        if (tag != null) {
            try {
                CompoundTag read = NbtIo.read(new DataInputStream(new ByteArrayInputStream(tag)), NbtAccounter.unlimitedHeap());
                entity.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), read));
            } catch (IOException | RuntimeException e) {
                NvLog.LOG.warn("Could not read what is written on {} at {}: {}", state.getBlock(), at, e.getMessage());
            }
        }
        ShipLightField.Light light = mesh.light().at(at.getX(), at.getY(), at.getZ());
        return new Fitting(entity, LightCoordsUtil.pack(light.getBlock(), light.getSky()));
    }
}
