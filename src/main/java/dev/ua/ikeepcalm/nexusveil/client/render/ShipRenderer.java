package dev.ua.ikeepcalm.nexusveil.client.render;

import dev.ua.ikeepcalm.nexusveil.client.NvLog;
import dev.ua.ikeepcalm.nexusveil.client.ship.ClientShip;
import dev.ua.ikeepcalm.nexusveil.core.voxel.VoxelModel;
import net.minecraft.client.Minecraft;

import lombok.Data;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

public class ShipRenderer {

    @Data
    public static class Built {
        private final ShipGpu gpu;
        private final ShipMesh mesh;
        // The model this answers for: the mesh's own, or a newer one that failed to build and must not be retried.
        private final VoxelModel model;

        public ShipQuads getCpu() {
            return this.mesh == null ? null : this.mesh.cpu();
        }
    }

    @Data
    private static class Pending {
        private final VoxelModel model;
        private final Future<ShipMesh> mesh;
    }

    private static final ShipMesher MESHER = new ShipMesher();
    private static final Map<Integer, Built> HULLS = new HashMap<>();
    private static final Map<Integer, String> FAILURES = new HashMap<>();
    // One thread: the mesher owns a single SectionCompiler and SectionBufferBuilderPack, neither shareable.
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(
            Thread.ofPlatform().daemon().name("nv-mesher").factory());
    private static final Map<Integer, Pending> PENDING = new HashMap<>();

    private static volatile boolean stale;
    private static volatile long prepareNanos;
    private static volatile long compileNanos;
    private static int meshed;
    private static String lastRemesh = "none";

    public static void mesh(ClientShip ship) {
        if (PENDING.containsKey(ship.handle()) || !ship.drawable()) {
            return;
        }
        // An edited hull keeps drawing its old mesh until the new one lands, so nothing blinks.
        Built held = HULLS.get(ship.handle());
        if (held != null && held.getModel() == ship.model()) {
            return;
        }
        try {
            long started = System.nanoTime();
            ShipMesher.Job job = MESHER.prepare(ship.model(), ship.transform().getOrigin(),
                    held == null ? null : held.getMesh());
            prepareNanos += System.nanoTime() - started;
            if (job == null) {
                return;
            }
            PENDING.put(ship.handle(), new Pending(ship.model(), WORKER.submit(() -> {
                long compiling = System.nanoTime();
                ShipMesh mesh = MESHER.compile(job);
                if (Shaders.installed()) {
                    try {
                        mesh.cpu(ShipQuads.of(mesh));
                    } catch (RuntimeException e) {
                        ShipShaderPass.fail("copying the mesh", e);
                    }
                }
                compileNanos += System.nanoTime() - compiling;
                return mesh;
            })));
        } catch (RuntimeException | LinkageError e) {
            fail(ship.handle(), ship.identity().getName(), ship.model(), e);
        }
    }

    // Called from the reload listener; the rebuild waits for the reload to finish, or it would mesh against the old atlas.
    public static void invalidate() {
        stale = true;
    }

    public static void collect() {
        if (stale && Minecraft.getInstance().gui.overlay() == null) {
            stale = false;
            NvLog.LOG.info("Resources reloaded; rebuilding {} hull(s)", HULLS.size());
            clear();
            MESHER.reset();
        }
        if (PENDING.isEmpty()) {
            return;
        }
        PENDING.entrySet().removeIf(entry -> {
            if (!entry.getValue().getMesh().isDone()) {
                return false;
            }
            try {
                ShipMesh mesh = entry.getValue().getMesh().get();
                Built replaced = HULLS.put(entry.getKey(), new Built(
                        ShipGpu.upload(mesh, "nexusveil/hull" + entry.getKey()), mesh, mesh.model()));
                FAILURES.remove(entry.getKey());
                if (replaced != null) {
                    ShipGpu.closeQuietly(replaced.getGpu());
                    lastRemesh = "%d section(s) of a hull with %d".formatted(mesh.rebuilt(), mesh.sectionCount());
                }
                meshed++;
            } catch (Exception e) {
                Throwable cause = e.getCause() == null ? e : e.getCause();
                fail(entry.getKey(), "#" + entry.getKey(), entry.getValue().getModel(), cause);
            }
            return true;
        });
    }

    private static void fail(int handle, String name, VoxelModel model, Throwable e) {
        NvLog.LOG.error("Could not build hull {}", name, e);
        // Stored against the model that failed so it is not retried every tick: the mesh she had before an edit, or an
        // empty hull, which FAILURES tells apart from a genuinely empty mesh.
        Built held = HULLS.get(handle);
        HULLS.put(handle, held == null ? new Built(new ShipGpu(), null, model) : new Built(held.getGpu(), held.getMesh(), model));
        FAILURES.put(handle, e.getClass().getSimpleName()
                + (e.getMessage() == null ? "" : ": " + e.getMessage()));
    }

    // Null while the hull path stands down, which is what turns collision, carry and picking off with it.
    public static Built built(int handle) {
        return available() ? HULLS.get(handle) : null;
    }

    public static String failure(int handle) {
        return FAILURES.get(handle);
    }

    public static int failures() {
        return FAILURES.size();
    }

    public static void forget(int handle) {
        FAILURES.remove(handle);
        Pending pending = PENDING.remove(handle);
        if (pending != null) {
            pending.getMesh().cancel(false);
        }
        Built gone = HULLS.remove(handle);
        if (gone != null) {
            ShipGpu.closeQuietly(gone.getGpu());
        }
    }

    public static void clear() {
        HULLS.values().forEach(built -> ShipGpu.closeQuietly(built.getGpu()));
        HULLS.clear();
        FAILURES.clear();
        PENDING.values().forEach(pending -> pending.getMesh().cancel(false));
        PENDING.clear();
        prepareNanos = 0;
        compileNanos = 0;
        meshed = 0;
        lastRemesh = "none";
    }

    public static int pending() {
        return PENDING.size();
    }

    public static String lastRemesh() {
        return lastRemesh;
    }

    public static int builtHulls() {
        return HULLS.size();
    }

    public static long gpuBytes() {
        long total = 0;
        for (Built built : HULLS.values()) {
            total += built.getGpu().bytes();
        }
        return total;
    }

    public static int sections() {
        int count = 0;
        for (Built built : HULLS.values()) {
            count += built.getMesh() == null ? 0 : built.getMesh().sectionCount();
        }
        return count;
    }

    public static int quads() {
        int count = 0;
        for (Built built : HULLS.values()) {
            count += built.getMesh() == null ? 0 : built.getMesh().quads();
        }
        return count;
    }

    public static double meanPrepareMillis() {
        return meshed == 0 ? 0.0 : prepareNanos / 1_000_000.0 / meshed;
    }

    public static double meanCompileMillis() {
        return meshed == 0 ? 0.0 : compileNanos / 1_000_000.0 / meshed;
    }

    public static boolean available() {
        return ShipDrawPass.usable() && (!Shaders.active() || ShipShaderPass.usable());
    }
}
