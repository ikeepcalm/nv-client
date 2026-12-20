package dev.ua.ikeepcalm.nexusveil.client.helm;

import com.google.gson.Gson;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.Identifier;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

// The same wheel the server's Model Engine draws, written out by `python tools/helmmodel.py --client` in the plugin.
public class HelmModel {

    public static final Identifier TEXTURE = Identifier.fromNamespaceAndPath("nexusveil-client", "textures/helm/wheel.png");
    private static final String PATH = "/assets/nexusveil-client/helm/wheel.json";

    public static class Cube {
        private float[] from;
        private float[] to;
        private float turn;
        // north, south, east, west, up, down; u0 v0 u1 v1 as fractions of the texture.
        private float[][] uv;
    }

    private static class Parts {
        private Cube[] wheel;
        private Cube[] stand;
    }

    private static Parts parts;

    private HelmModel() {
    }

    private static Parts parts() {
        if (parts == null) {
            try (InputStream in = HelmModel.class.getResourceAsStream(PATH)) {
                if (in == null) {
                    throw new IllegalStateException(PATH + " is missing from the jar");
                }
                parts = new Gson().fromJson(new InputStreamReader(in, StandardCharsets.UTF_8), Parts.class);
            } catch (IOException e) {
                throw new IllegalStateException("Could not read " + PATH, e);
            }
        }
        return parts;
    }

    // The pose must already put the hub at the origin with the helmsman on the -Z side, in 1/16 blocks.
    public static void drawWheel(PoseStack.Pose pose, VertexConsumer consumer, int light) {
        draw(parts().wheel, pose, consumer, light);
    }

    public static void drawStand(PoseStack.Pose pose, VertexConsumer consumer, int light) {
        draw(parts().stand, pose, consumer, light);
    }

    private static void draw(Cube[] cubes, PoseStack.Pose pose, VertexConsumer consumer, int light) {
        for (Cube cube : cubes) {
            box(pose, consumer, cube.from, cube.to, cube.turn, cube.uv, light);
        }
    }

    // Turned about its own centre on Z, the only rotation the wheel's cubes use.
    public static void box(PoseStack.Pose pose, VertexConsumer out, float[] a, float[] b, float turnDegrees, float[][] uv, int light) {
        float cx = (a[0] + b[0]) / 2f;
        float cy = (a[1] + b[1]) / 2f;
        float cos = (float) Math.cos(Math.toRadians(turnDegrees));
        float sin = (float) Math.sin(Math.toRadians(turnDegrees));
        Corner corner = (x, y, z, u, v, nx, ny, nz) -> {
            float rx = cx + (x - cx) * cos - (y - cy) * sin;
            float ry = cy + (x - cx) * sin + (y - cy) * cos;
            out.addVertex(pose, rx, ry, z).setColor(255, 255, 255, 255).setUv(u, v)
                    .setOverlay(OverlayTexture.NO_OVERLAY).setLight(light)
                    .setNormal(pose, nx * cos - ny * sin, nx * sin + ny * cos, nz);
        };
        face(corner, uv[0], 0, 0, -1, b[0], b[1], a[2], b[0], a[1], a[2], a[0], a[1], a[2], a[0], b[1], a[2]);
        face(corner, uv[1], 0, 0, 1, a[0], b[1], b[2], a[0], a[1], b[2], b[0], a[1], b[2], b[0], b[1], b[2]);
        face(corner, uv[2], 1, 0, 0, b[0], b[1], b[2], b[0], a[1], b[2], b[0], a[1], a[2], b[0], b[1], a[2]);
        face(corner, uv[3], -1, 0, 0, a[0], b[1], a[2], a[0], a[1], a[2], a[0], a[1], b[2], a[0], b[1], b[2]);
        face(corner, uv[4], 0, 1, 0, a[0], b[1], a[2], a[0], b[1], b[2], b[0], b[1], b[2], b[0], b[1], a[2]);
        face(corner, uv[5], 0, -1, 0, a[0], a[1], b[2], a[0], a[1], a[2], b[0], a[1], a[2], b[0], a[1], b[2]);
    }

    private interface Corner {
        void at(float x, float y, float z, float u, float v, float nx, float ny, float nz);
    }

    private static void face(Corner corner, float[] uv, float nx, float ny, float nz, float... p) {
        corner.at(p[0], p[1], p[2], uv[0], uv[1], nx, ny, nz);
        corner.at(p[3], p[4], p[5], uv[0], uv[3], nx, ny, nz);
        corner.at(p[6], p[7], p[8], uv[2], uv[3], nx, ny, nz);
        corner.at(p[9], p[10], p[11], uv[2], uv[1], nx, ny, nz);
    }
}
