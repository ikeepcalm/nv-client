package dev.ua.ikeepcalm.nexusveil.client.ship;

import dev.ua.ikeepcalm.nexusveil.client.config.NvSettings;
import dev.ua.ikeepcalm.nexusveil.client.render.ShipBlockStates;
import dev.ua.ikeepcalm.nexusveil.core.math.ShipTransform;
import dev.ua.ikeepcalm.nexusveil.core.math.Vec3d;
import dev.ua.ikeepcalm.nexusveil.core.net.NvShipAdd;
import dev.ua.ikeepcalm.nexusveil.core.net.NvShipMove;
import dev.ua.ikeepcalm.nexusveil.core.physics.HullRoll;
import dev.ua.ikeepcalm.nexusveil.core.physics.PoseExtrapolation;
import dev.ua.ikeepcalm.nexusveil.core.physics.ShipPose;
import dev.ua.ikeepcalm.nexusveil.core.voxel.VoxelModel;
import lombok.Data;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayDeque;

public class ClientShip {

    private static final double REPLAY_DELAY = 2.0;
    private static final int BUFFERED = 8;
    // Prediction (C3): how far past the newest packet a hull may be carried, how fast a correction is absorbed, and
    // how big a correction has to be to be a jump rather than an error, as after a collision stop or a teleport.
    private static final double MAX_LEAD = 6.0;
    private static final double ERROR_KEPT_PER_TICK = 0.6;
    private static final double SNAP_BLOCKS = 2.0;
    private static final double SNAP_RADIANS = Math.toRadians(10.0);

    @Data
    private static class Received {
        private final long tick;
        private final ShipPose pose;
        private final Vec3d velocity;
    }

    private final NvShipAdd identity;
    private VoxelModel model;
    private BlockState[] blockStates;
    private final ArrayDeque<Received> received = new ArrayDeque<>(BUFFERED);
    private double clock = Double.NaN;
    private ShipPose previous;
    private ShipPose current = ShipPose.upright(ShipTransform.IDENTITY);
    private float roll;
    private float bow;
    private NvShipMove.Entry lastMove;
    private boolean announced;
    private int ticksSinceNewest;
    private Received basisOlder;
    private Received basisNewer;
    private Vec3d originError = Vec3d.ZERO;
    private double yawError;
    private double lead;

    public ClientShip(NvShipAdd identity) {
        this.identity = identity;
    }

    public int handle() {
        return this.identity.getHandle();
    }

    public NvShipAdd identity() {
        return this.identity;
    }

    public VoxelModel model() {
        return this.model;
    }

    public void model(VoxelModel model) {
        this.model = model;
        this.blockStates = null;
    }

    public BlockState[] blockStates() {
        if (this.blockStates == null && this.model != null) {
            this.blockStates = ShipBlockStates.resolve(this.model.palette());
        }
        return this.blockStates;
    }

    public boolean drawable() {
        return this.model != null;
    }

    // True when what the server believes about this hull must change; it starts out believing we draw nothing.
    public boolean announce(boolean drawing) {
        boolean wanted = drawing && drawable();
        if (this.announced == wanted) {
            return false;
        }
        this.announced = wanted;
        return true;
    }

    public boolean announced() {
        return this.announced;
    }

    public void move(NvShipMove.Entry entry, long tick) {
        this.roll = entry.getRoll();
        this.bow = entry.getBow();
        this.lastMove = entry;
        ShipPose pose = new ShipPose(new ShipTransform(entry.getOrigin(), entry.getYaw()),
                entry.getRoll() * NvSettings.get().getHeelScale(), HullRoll.forward(entry.getBow()), entry.getRollCentre());
        if (!this.received.isEmpty() && tick <= this.received.peekLast().getTick()) {
            this.received.clear();
        }
        if (this.received.size() == BUFFERED) {
            this.received.removeFirst();
        }
        this.received.addLast(new Received(tick, pose, entry.getVelocity()));
        this.ticksSinceNewest = 0;
    }

    public void latch(double oneWayTicks) {
        if (this.received.isEmpty()) {
            return;
        }
        if (NvSettings.get().isPrediction()) {
            predict(oneWayTicks);
        } else {
            replay();
        }
        this.ticksSinceNewest++;
    }

    // Shows the hull where the server has her now: the newest pose carried forward by its age and half the ping.
    // A new packet does not move her; the difference becomes an error that decays, so the deck never jumps.
    private void predict(double oneWayTicks) {
        Received newest = this.received.peekLast();
        Received older = before(newest);
        this.lead = Math.clamp(this.ticksSinceNewest + oneWayTicks, 0.0, MAX_LEAD);
        ShipTransform raw = carried(older, newest, this.lead);
        if (newest != this.basisNewer && this.basisNewer != null) {
            double aheadOfOldBasis = newest.getTick() + this.lead - this.basisNewer.getTick();
            ShipTransform old = carried(this.basisOlder, this.basisNewer, Math.min(aheadOfOldBasis, MAX_LEAD * 2));
            this.originError = old.getOrigin().add(this.originError).sub(raw.getOrigin());
            this.yawError = PoseExtrapolation.wrap(old.getYawRadians() + this.yawError - raw.getYawRadians());
            if (this.originError.length() > SNAP_BLOCKS || Math.abs(this.yawError) > SNAP_RADIANS) {
                this.originError = Vec3d.ZERO;
                this.yawError = 0.0;
            }
        }
        this.basisOlder = older;
        this.basisNewer = newest;
        ShipPose at = newest.getPose();
        ShipPose shown = new ShipPose(new ShipTransform(raw.getOrigin().add(this.originError), raw.getYawRadians() + this.yawError),
                at.getRollRadians(), at.getRollAxis(), at.getRollCentre());
        this.originError = this.originError.mul(ERROR_KEPT_PER_TICK);
        this.yawError *= ERROR_KEPT_PER_TICK;
        this.previous = this.previous == null ? shown : this.current;
        this.current = shown;
    }

    private static ShipTransform carried(Received older, Received newer, double ahead) {
        if (older == null) {
            return newer.getPose().getTransform();
        }
        return PoseExtrapolation.extrapolate(older.getPose().getTransform(), newer.getPose().getTransform(),
                newer.getTick() - older.getTick(), ahead);
    }

    private Received before(Received newest) {
        Received last = null;
        for (Received entry : this.received) {
            if (entry == newest) {
                return last;
            }
            last = entry;
        }
        return null;
    }

    private void replay() {
        double target = this.received.peekLast().getTick() - REPLAY_DELAY;
        if (Double.isNaN(this.clock) || Math.abs(target - this.clock) > 6.0) {
            this.clock = target;
        } else {
            this.clock += 1.0 + Math.clamp((target - this.clock) * 0.1, -0.2, 0.2);
        }
        this.previous = this.previous == null ? sample(this.clock) : this.current;
        this.current = sample(this.clock);
    }

    private ShipPose sample(double at) {
        Received before = null;
        for (Received entry : this.received) {
            if (entry.getTick() > at) {
                if (before == null) {
                    return entry.getPose();
                }
                return ShipPose.lerp(before.getPose(), entry.getPose(), (at - before.getTick()) / (entry.getTick() - before.getTick()));
            }
            before = entry;
        }
        return before.getPose();
    }

    public ShipPose pose() {
        return this.current;
    }

    public ShipPose previousPose() {
        return this.previous;
    }

    public ShipPose renderPose(float partialTick) {
        return this.previous == null ? this.current : ShipPose.lerp(this.previous, this.current, partialTick);
    }

    public ShipTransform transform() {
        return this.current.getTransform();
    }

    public NvShipMove.Entry lastMove() {
        return this.lastMove;
    }

    public float bow() {
        return this.bow;
    }

    public float roll() {
        return this.roll;
    }

    public Vec3d velocity() {
        return this.received.isEmpty() ? Vec3d.ZERO : this.received.peekLast().getVelocity();
    }

    // The server tick the current pose was replayed from: what a claim resolved against. A predicted pose has no server
    // tick of its own, so it answers with the newest one received; AboardEnvelope bounds lag with it, nothing more.
    public long poseTick() {
        if (NvSettings.get().isPrediction() || Double.isNaN(this.clock)) {
            return tick();
        }
        return (long) Math.floor(this.clock);
    }

    public double lead() {
        return this.lead;
    }

    public double errorBlocks() {
        return this.originError.length();
    }

    public long tick() {
        return this.received.isEmpty() ? 0L : this.received.peekLast().getTick();
    }
}
