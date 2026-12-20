package dev.ua.ikeepcalm.nexusveil.client.helm;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.ua.ikeepcalm.nexusveil.client.NvLog;
import dev.ua.ikeepcalm.nexusveil.client.config.NvSettings;
import dev.ua.ikeepcalm.nexusveil.client.render.ShipRenderer;
import dev.ua.ikeepcalm.nexusveil.client.ship.ClientShip;
import dev.ua.ikeepcalm.nexusveil.core.math.Vec3d;
import dev.ua.ikeepcalm.nexusveil.core.net.NvHelm;
import dev.ua.ikeepcalm.nexusveil.core.physics.ShipPose;
import dev.ua.ikeepcalm.nexusveil.core.render.ShipDrawTransform;
import dev.ua.ikeepcalm.nexusveil.core.ship.HelmGrip;
import dev.ua.ikeepcalm.nexusveil.core.voxel.ShipLightField;
import dev.ua.ikeepcalm.nexusveil.core.voxel.VoxelModel;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelSubmitContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.resources.Identifier;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.PlayerModelPart;
import net.minecraft.world.entity.player.PlayerModelType;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;

// The helmsman's own view of the wheel: drawn on the hull this client predicts, with his own arms on its spokes. The
// server's wheel and body are entities that trail the hull by the ping; they are hidden only while these replace them.
public class HelmView {

    private static final float PIXEL = 1f / 16f;
    private static final float ARM_PIXEL = PIXEL * 0.9375f;
    private static final float GRIP_RADIUS = 9.0f * PIXEL;
    private static final float GRIP_FRONT = 0.5f * PIXEL;
    private static final float RELEASE_LIFT = 0.10f;
    // Where the elbows hang, from the deck under him: below his eyes and outside his shoulders.
    private static final float ELBOW_UP = 0.95f;
    private static final float ELBOW_OUT = 0.55f;
    private static final float ELBOW_BACK = 0.10f;
    private static final double HAND_SPEED = 14.0;

    private static final double[] HANDS = {-HelmGrip.COMFORTABLE, HelmGrip.COMFORTABLE};
    private static int handsFor = -1;
    private static long handsAt;
    private static boolean broken;

    private HelmView() {
    }

    private static ClientShip drawn() {
        return broken || !NvSettings.get().isHelmView() ? null : ClientHelm.steering();
    }

    public static boolean active() {
        return drawn() != null;
    }

    // The server's wheel rides its base entity and his body rides him; from outside, his body is still wanted.
    public static boolean replaces(Entity entity) {
        if (!(entity instanceof Display) || ClientHelm.current() == null || drawn() == null) {
            return false;
        }
        Minecraft minecraft = Minecraft.getInstance();
        Entity vehicle = entity.getVehicle();
        return vehicle != null && (vehicle.getId() == ClientHelm.current().getStation().getWheelEntity()
                || vehicle == minecraft.player && minecraft.options.getCameraType().isFirstPerson());
    }

    public static void draw(LevelSubmitContext context) {
        ClientShip ship = drawn();
        if (ship == null) {
            handsFor = -1;
            return;
        }
        try {
            submit(context, ship);
        } catch (RuntimeException | LinkageError e) {
            broken = true;
            NvLog.LOG.error("The first-person helm failed; the server's wheel is shown instead", e);
        }
    }

    private static void submit(LevelSubmitContext context, ClientShip ship) {
        Minecraft minecraft = Minecraft.getInstance();
        NvHelm.Station station = ClientHelm.current().getStation();
        float partial = minecraft.getDeltaTracker().getGameTimeDeltaPartialTick(true);
        float spin = ClientHelm.spin(partial);
        ShipPose pose = ship.renderPose(partial);
        Vec3 camera = context.levelState().cameraRenderState.pos;
        int light = light(ship, station.getStand());

        Matrix4f rotation = ShipDrawTransform.hullRotation(pose);
        Vector3f hub = relative(pose.toWorld(station.getHub()), camera);
        // The model's helmsman stands on -Z; turn that side to where this one stands.
        double facing = station.getFacing();
        Matrix4f wheel = new Matrix4f().translation(hub).mul(rotation)
                .rotateY((float) Math.atan2(-Math.cos(facing), -Math.sin(facing)));

        PoseStack stack = new PoseStack();
        stack.last().set(context.poseStack().last());
        stack.pushPose();
        stack.mulPose(new Matrix4f(wheel).scale(PIXEL));
        context.submitNodeCollector().order(0).submitCustomGeometry(stack, RenderTypes.entityCutout(HelmModel.TEXTURE),
                (at, consumer) -> HelmModel.drawStand(at, consumer, light));
        stack.popPose();
        stack.pushPose();
        stack.mulPose(new Matrix4f(wheel).rotateZ(spin).scale(PIXEL));
        context.submitNodeCollector().order(0).submitCustomGeometry(stack, RenderTypes.entityCutout(HelmModel.TEXTURE),
                (at, consumer) -> HelmModel.drawWheel(at, consumer, light));
        stack.popPose();

        if (minecraft.options.getCameraType().isFirstPerson()) {
            arms(context, stack, ship.handle(), wheel, hub, relative(pose.toWorld(station.getStand()), camera), spin, light);
        }
    }

    private static void arms(LevelSubmitContext context, PoseStack stack, int handle, Matrix4f wheel, Vector3f hub,
                             Vector3f stand, float spin, int light) {
        LocalPlayer player = Minecraft.getInstance().player;
        Identifier skin = player.getSkin().body().texturePath();
        boolean slim = player.getSkin().model() == PlayerModelType.SLIM;
        Vector3f ahead = new Vector3f(hub.x - stand.x, 0f, hub.z - stand.z).normalize();
        Vector3f right = new Vector3f(ahead).cross(0f, 1f, 0f);
        double keep = follow(handle);
        for (int side = 0; side < 2; side++) {
            float sign = side == 0 ? -1f : 1f;
            double held = HelmGrip.spoke(sign * HelmGrip.COMFORTABLE, Math.toDegrees(spin));
            HANDS[side] = held + (HANDS[side] - held) * keep;
            // Off the wheel a little while it reaches for the next spoke.
            float lift = (float) Math.min(1.0, Math.abs(held - HANDS[side]) / 22.5) * RELEASE_LIFT;
            double angle = Math.toRadians(HANDS[side]);
            Vector3f hand = wheel.transformPosition(new Vector3f((float) -Math.sin(angle) * GRIP_RADIUS,
                    (float) Math.cos(angle) * GRIP_RADIUS, -GRIP_FRONT - lift));
            Vector3f elbow = new Vector3f(stand).add(0f, ELBOW_UP, 0f)
                    .add(new Vector3f(right).mul(sign * ELBOW_OUT)).sub(new Vector3f(ahead).mul(ELBOW_BACK));
            boolean sleeve = player.isModelPartShown(side == 0 ? PlayerModelPart.LEFT_SLEEVE : PlayerModelPart.RIGHT_SLEEVE);
            arm(context, stack, skin, slim, side == 0, sleeve, hand, elbow, ahead, light);
        }
    }

    // How much of each hand's lag is left after this frame: the same motion at any frame rate.
    private static double follow(int handle) {
        long now = System.nanoTime();
        double seconds = handsFor == handle ? Math.min(0.25, (now - handsAt) / 1.0e9) : 1.0;
        handsFor = handle;
        handsAt = now;
        return Math.exp(-HAND_SPEED * seconds);
    }

    private static void arm(LevelSubmitContext context, PoseStack stack, Identifier skin, boolean slim, boolean left,
                            boolean sleeve, Vector3f hand, Vector3f elbow, Vector3f ahead, int light) {
        Vector3f along = new Vector3f(elbow).sub(hand).normalize();
        Vector3f across = new Vector3f(along).cross(ahead).normalize();
        Vector3f front = new Vector3f(across).cross(along);
        Matrix4f frame = new Matrix4f(across.x, across.y, across.z, 0f, along.x, along.y, along.z, 0f,
                front.x, front.y, front.z, 0f, hand.x, hand.y, hand.z, 1f).scale(ARM_PIXEL);
        float half = slim ? 1.5f : 2f;
        stack.pushPose();
        stack.mulPose(frame);
        context.submitNodeCollector().order(0).submitCustomGeometry(stack, RenderTypes.entityTranslucent(skin), (at, consumer) -> {
            HelmModel.box(at, consumer, new float[]{-half, -1.5f, -2f}, new float[]{half, 10.5f, 2f}, 0f,
                    skinUv(left ? 32 : 40, left ? 48 : 16, slim ? 3 : 4), light);
            if (sleeve) {
                HelmModel.box(at, consumer, new float[]{-half - 0.25f, -1.75f, -2.25f}, new float[]{half + 0.25f, 10.75f, 2.25f}, 0f,
                        skinUv(left ? 48 : 40, left ? 48 : 32, slim ? 3 : 4), light);
            }
        });
        stack.popPose();
    }

    // The skin's own layout for a 12-long, 4-deep limb at (u, v): the shoulder is the top of the box, the fist the bottom.
    private static float[][] skinUv(int u, int v, int width) {
        return new float[][]{
                uv(u + 4, v + 4, width, 12), uv(u + 8 + width, v + 4, width, 12),
                uv(u + 4 + width, v + 4, 4, 12), uv(u, v + 4, 4, 12),
                uv(u + 4, v, width, 4), uv(u + 4 + width, v, width, 4)};
    }

    private static float[] uv(int u, int v, int width, int height) {
        return new float[]{u / 64f, v / 64f, (u + width) / 64f, (v + height) / 64f};
    }

    private static int light(ClientShip ship, Vec3d at) {
        ShipRenderer.Built built = ShipRenderer.built(ship.handle());
        if (built == null || built.getMesh() == null) {
            return LightCoordsUtil.FULL_BRIGHT;
        }
        VoxelModel model = built.getMesh().model();
        ShipLightField.Light light = built.getMesh().light().at(
                Math.clamp((int) Math.floor(at.getX()), 0, model.sizeX() - 1),
                Math.clamp((int) Math.floor(at.getY()) + 1, 0, model.sizeY()),
                Math.clamp((int) Math.floor(at.getZ()), 0, model.sizeZ() - 1));
        return LightCoordsUtil.pack(light.getBlock(), light.getSky());
    }

    private static Vector3f relative(Vec3d world, Vec3 camera) {
        return new Vector3f((float) (world.getX() - camera.x), (float) (world.getY() - camera.y), (float) (world.getZ() - camera.z));
    }
}
