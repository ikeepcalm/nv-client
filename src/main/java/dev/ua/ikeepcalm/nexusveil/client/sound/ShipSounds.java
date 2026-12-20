package dev.ua.ikeepcalm.nexusveil.client.sound;

import dev.ua.ikeepcalm.nexusveil.client.config.NvSettings;
import dev.ua.ikeepcalm.nexusveil.client.net.NvNetworking;
import dev.ua.ikeepcalm.nexusveil.client.ship.ClientShip;
import dev.ua.ikeepcalm.nexusveil.core.math.Vec3d;
import dev.ua.ikeepcalm.nexusveil.core.net.NvShipMove;
import dev.ua.ikeepcalm.nexusveil.core.net.NvWelcome;
import dev.ua.ikeepcalm.nexusveil.core.ship.YawPivot;
import dev.ua.ikeepcalm.nexusveil.core.voxel.LocalPos;
import dev.ua.ikeepcalm.nexusveil.core.voxel.VoxelModel;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Function;

// ShipAmbience's sounds and volumes, from where they come from: water along the hull's side, wind and canvas overhead,
// the creak at her stern. The server plays none of these to a client that draws the ship.
public class ShipSounds {

    private static final int LOOP_PERIOD_TICKS = 40;
    private static final int CREAK_STEP = 15;
    private static final double EARSHOT = 24.0;

    private static class State {
        private int tick;
        private int lastRudder;
    }

    private static final Map<Integer, State> STATES = new HashMap<>();

    private ShipSounds() {
    }

    public static void tick(Iterable<ClientShip> ships) {
        NvWelcome welcome = NvNetworking.welcome();
        if (welcome == null || welcome.getSounds().getVolume() <= 0f || !NvSettings.get().isSounds()) {
            return;
        }
        for (ClientShip ship : ships) {
            NvShipMove.Entry move = ship.lastMove();
            if (move == null || !ship.drawable() || !move.getRig().isAudible() || !near(ship)) {
                continue;
            }
            sail(ship, move.getRig(), welcome.getSounds());
        }
    }

    private static void sail(ClientShip ship, NvShipMove.Rig rig, NvWelcome.Sounds sounds) {
        State state = STATES.computeIfAbsent(ship.handle(), ignored -> new State());
        if (Math.abs(rig.getRudder() - state.lastRudder) >= CREAK_STEP) {
            state.lastRudder = rig.getRudder();
            play(ship, sounds, sounds.getCreak(), 0.5, 0.45 + Math.random() * 0.2, ShipSounds::stern);
        }
        if (++state.tick % LOOP_PERIOD_TICKS != 0) {
            return;
        }
        Vec3d velocity = ship.velocity();
        double speed = Math.hypot(velocity.getX(), velocity.getZ());
        double trim = rig.getTrim() / 100.0;
        double drive = rig.getDrive() / 100.0;
        if (trim > 0.05 && drive > 0.1) {
            play(ship, sounds, sounds.getWind(), 0.35 * trim * drive, 0.8, ShipSounds::overhead);
        }
        if (speed > 0.03) {
            play(ship, sounds, sounds.getWater(), 0.6 * Math.min(speed / 0.15, 1.0), 0.6 + speed * 2.0, ShipSounds::alongside);
        }
        if (rig.isLuffing()) {
            play(ship, sounds, sounds.getLuff(), 0.5, 0.7, ShipSounds::overhead);
        }
    }

    private static void play(ClientShip ship, NvWelcome.Sounds sounds, String id, double volume, double pitch,
                             Function<ClientShip, Vec3d> place) {
        Identifier sound = id.isEmpty() ? null : Identifier.tryParse(id);
        if (sound != null) {
            Minecraft.getInstance().getSoundManager().play(new ShipSound(sound, SoundSource.AMBIENT,
                    (float) (volume * sounds.getVolume()), (float) pitch, ship, place));
        }
    }

    public static void at(ClientShip ship, LocalPos block, String id) {
        Minecraft.getInstance().getSoundManager().play(new ShipSound(Identifier.parse(id), SoundSource.BLOCKS, 0.5f,
                0.9f + (float) Math.random() * 0.1f, ship, hull -> hull.pose().toWorld(block.centre())));
    }

    public static void forget(int handle) {
        STATES.remove(handle);
    }

    public static void clear() {
        STATES.clear();
    }

    private static Vec3 ear() {
        return Minecraft.getInstance().gameRenderer.mainCamera().position();
    }

    private static Vec3d local(ClientShip ship) {
        Vec3 ear = ear();
        return ship.pose().toLocal(new Vec3d(ear.x, ear.y, ear.z));
    }

    private static boolean near(ClientShip ship) {
        VoxelModel model = ship.model();
        Vec3d at = local(ship);
        double dx = at.getX() - Math.clamp(at.getX(), 0.0, (double) model.sizeX());
        double dy = at.getY() - Math.clamp(at.getY(), 0.0, (double) model.sizeY());
        double dz = at.getZ() - Math.clamp(at.getZ(), 0.0, (double) model.sizeZ());
        return dx * dx + dy * dy + dz * dz < EARSHOT * EARSHOT;
    }

    // The nearest point of her waterline, so it is heard all along a deck longer than a sound carries.
    private static Vec3d alongside(ClientShip ship) {
        VoxelModel model = ship.model();
        Vec3d at = local(ship);
        double x = Math.clamp(at.getX(), 0.0, (double) model.sizeX());
        double z = Math.clamp(at.getZ(), 0.0, (double) model.sizeZ());
        double toX = Math.min(x, model.sizeX() - x);
        double toZ = Math.min(z, model.sizeZ() - z);
        if (toX < toZ) {
            x = x < model.sizeX() / 2.0 ? 0.0 : model.sizeX();
        } else {
            z = z < model.sizeZ() / 2.0 ? 0.0 : model.sizeZ();
        }
        return ship.pose().toWorld(new Vec3d(x, waterline(ship), z));
    }

    private static Vec3d overhead(ClientShip ship) {
        VoxelModel model = ship.model();
        Vec3d at = local(ship);
        return ship.pose().toWorld(new Vec3d(Math.clamp(at.getX(), 0.0, (double) model.sizeX()),
                Math.clamp(Math.max(at.getY() + 3.0, model.sizeY() * 0.5), 0.0, (double) model.sizeY()),
                Math.clamp(at.getZ(), 0.0, (double) model.sizeZ())));
    }

    private static Vec3d stern(ClientShip ship) {
        VoxelModel model = ship.model();
        Vec3d stern = YawPivot.localOf(model.sizeX(), model.sizeZ(), ship.bow(), YawPivot.STERN);
        return ship.pose().toWorld(new Vec3d(stern.getX(), waterline(ship) + 2.0, stern.getZ()));
    }

    private static double waterline(ClientShip ship) {
        return Minecraft.getInstance().level.getSeaLevel() - ship.transform().getOrigin().getY();
    }
}
