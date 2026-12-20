package dev.ua.ikeepcalm.nexusveil.client.ship;

import dev.ua.ikeepcalm.nexusveil.client.NvLog;
import dev.ua.ikeepcalm.nexusveil.client.collision.ShipCarry;
import dev.ua.ikeepcalm.nexusveil.client.collision.ShipCollision;
import dev.ua.ikeepcalm.nexusveil.client.helm.ClientHelm;
import dev.ua.ikeepcalm.nexusveil.client.net.NvNetworking;
import dev.ua.ikeepcalm.nexusveil.client.render.ShipEffects;
import dev.ua.ikeepcalm.nexusveil.client.render.ShipFittings;
import dev.ua.ikeepcalm.nexusveil.client.render.ShipRenderer;
import dev.ua.ikeepcalm.nexusveil.client.sound.ShipSounds;
import dev.ua.ikeepcalm.nexusveil.core.net.NvFittings;
import dev.ua.ikeepcalm.nexusveil.core.net.NvGeometry;
import dev.ua.ikeepcalm.nexusveil.core.net.NvShipAdd;
import dev.ua.ikeepcalm.nexusveil.core.net.NvShipEdit;
import dev.ua.ikeepcalm.nexusveil.core.net.NvShipMove;
import dev.ua.ikeepcalm.nexusveil.core.net.NvShipRemove;
import dev.ua.ikeepcalm.nexusveil.core.voxel.GeometryCodec;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.PlayerInfo;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class ClientFleet {

    private static final Map<Integer, ClientShip> SHIPS = new LinkedHashMap<>();
    private static final GeometryCache CACHE = new GeometryCache();
    private static final GeometryAssembler ASSEMBLER = new GeometryAssembler(CACHE);

    private static long lastMoveTick;
    private static long movesReceived;
    private static long editsApplied;
    private static long editsRefused;

    private ClientFleet() {
    }

    public static void add(NvShipAdd identity) {
        ClientShip ship = new ClientShip(identity);
        SHIPS.put(identity.getHandle(), ship);
        NvLog.LOG.info("Ship {} ({}) joined the view: {}x{}x{}, {} solid, digest {}",
                identity.getHandle(), identity.getName(), identity.getSizeX(), identity.getSizeY(),
                identity.getSizeZ(), identity.getSolidCount(), identity.getDigest());

        fetch(ship);
    }

    private static void fetch(ClientShip ship) {
        NvShipAdd identity = ship.identity();
        ASSEMBLER.forget(identity.getHandle());
        ship.model(ASSEMBLER.cached(identity));
        if (!ship.drawable()) {
            ShipRenderer.forget(identity.getHandle());
        }
        // Asked for even on a cache hit: the digest we send is what stops an edited hull drawing stale.
        NvNetworking.requestGeometry(identity.getHandle(), CACHE.digestOf(identity.getDigest()));
    }

    // The new model is enough: collision reads it at once, and the renderer re-meshes a hull whose model has changed.
    public static void edit(NvShipEdit edit) {
        ClientShip ship = SHIPS.get(edit.getHandle());
        if (ship == null) {
            return;
        }
        if (ship.drawable() && ship.identity().getDigest().equals(edit.getBase())) {
            ship.edit(edit);
            editsApplied++;
            return;
        }
        editsRefused++;
        NvLog.LOG.warn("Ship {} was edited from a hull this client does not hold; fetching it whole", edit.getHandle());
        ship.replace(edit);
        NvNetworking.ready(edit.getHandle(), false);
        fetch(ship);
    }

    public static void keep(ClientShip ship) {
        if (ship.drawable() && !CACHE.has(ship.identity().getDigest())) {
            CACHE.write(ship.identity().getDigest(), GeometryCodec.encodePalette(ship.model().palette().entries()),
                    GeometryCodec.encodeIndices(ship.model()));
        }
    }

    public static long editsApplied() {
        return editsApplied;
    }

    public static long editsRefused() {
        return editsRefused;
    }

    public static void geometry(NvGeometry part) {
        ClientShip ship = SHIPS.get(part.getHandle());
        if (ship == null) {
            ASSEMBLER.forget(part.getHandle());
            return;
        }
        ship.model(ASSEMBLER.accept(ship.identity(), part));
    }

    public static void fittings(NvFittings fittings) {
        ClientShip ship = SHIPS.get(fittings.getHandle());
        if (ship != null) {
            ship.fittings(fittings);
        }
    }

    public static void move(NvShipMove update) {
        lastMoveTick = update.getTick();
        movesReceived++;
        for (NvShipMove.Entry entry : update.getShips()) {
            ClientShip ship = SHIPS.get(entry.getHandle());
            if (ship != null) {
                ship.move(entry, update.getTick());
            }
        }
    }

    public static void remove(NvShipRemove removal) {
        ASSEMBLER.forget(removal.getHandle());
        ShipRenderer.forget(removal.getHandle());
        ShipEffects.forget(removal.getHandle());
        ShipFittings.forget(removal.getHandle());
        ShipSounds.forget(removal.getHandle());
        ClientShip gone = SHIPS.remove(removal.getHandle());
        if (gone != null) {
            NvLog.LOG.info("Ship {} ({}) left the view: {}",
                    removal.getHandle(), gone.identity().getName(), removal.getReason());
        }
    }

    private static double latencyMs = Double.NaN;

    public static void latch() {
        double oneWayTicks = oneWayTicks();
        for (ClientShip ship : SHIPS.values()) {
            ship.latch(oneWayTicks);
        }
    }

    // Half the ping the server reports for us, smoothed: it is refreshed rarely and moves in steps.
    private static double oneWayTicks() {
        Minecraft client = Minecraft.getInstance();
        ClientPacketListener connection = client.getConnection();
        PlayerInfo info = connection == null || client.player == null ? null : connection.getPlayerInfo(client.player.getUUID());
        if (info != null) {
            double sample = info.getLatency();
            latencyMs = Double.isNaN(latencyMs) ? sample : latencyMs + (sample - latencyMs) * 0.1;
        }
        return Double.isNaN(latencyMs) ? 0.0 : latencyMs / 2.0 / 50.0;
    }

    public static double latencyMs() {
        return Double.isNaN(latencyMs) ? 0.0 : latencyMs;
    }

    public static ClientShip byHandle(int handle) {
        return SHIPS.get(handle);
    }

    public static Collection<ClientShip> all() {
        return List.copyOf(SHIPS.values());
    }

    public static int size() {
        return SHIPS.size();
    }

    public static long lastMoveTick() {
        return lastMoveTick;
    }

    public static long movesReceived() {
        return movesReceived;
    }

    public static GeometryAssembler assembler() {
        return ASSEMBLER;
    }

    public static int drawable() {
        int count = 0;
        for (ClientShip ship : SHIPS.values()) {
            if (ship.drawable()) {
                count++;
            }
        }
        return count;
    }

    public static void clear() {
        ShipCarry.forget();
        ShipCollision.clearCache();
        ShipRenderer.clear();
        ShipEffects.clear();
        ShipFittings.clear();
        ShipSounds.clear();
        ClientHelm.clear();
        ASSEMBLER.clear();
        SHIPS.clear();
        lastMoveTick = 0;
        movesReceived = 0;
        editsApplied = 0;
        editsRefused = 0;
    }
}
