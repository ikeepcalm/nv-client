package dev.ua.ikeepcalm.nexusveil.client.helm;

import dev.ua.ikeepcalm.nexusveil.client.render.ShipRenderer;
import dev.ua.ikeepcalm.nexusveil.client.ship.ClientFleet;
import dev.ua.ikeepcalm.nexusveil.client.ship.ClientShip;
import dev.ua.ikeepcalm.nexusveil.core.math.Vec3d;
import dev.ua.ikeepcalm.nexusveil.core.net.NvHelm;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.phys.Vec3;

// The wheel this player holds, as the server last described it.
public class ClientHelm {

    private static final int STALE_TICKS = 40;
    // Further than this from his seat he is being moved by something else, and it should win.
    private static final double MAX_SEAT_ERROR = 8.0;

    private static NvHelm newest;
    private static NvHelm current;
    private static NvHelm previous;
    private static int silentTicks;

    private ClientHelm() {
    }

    public static void accept(NvHelm helm) {
        if (!helm.isActive()) {
            clear();
            return;
        }
        newest = helm;
        silentTicks = 0;
    }

    public static void tick() {
        if (newest == null) {
            return;
        }
        if (++silentTicks > STALE_TICKS) {
            clear();
            return;
        }
        previous = current == null ? newest : current;
        current = newest;
    }

    public static void clear() {
        newest = null;
        current = null;
        previous = null;
        silentTicks = 0;
    }

    public static NvHelm current() {
        return current;
    }

    public static float spin(float partialTick) {
        return previous.getSpin() + (current.getSpin() - previous.getSpin()) * partialTick;
    }

    // The hull he steers, only once this client draws her: until then the server's wheel and seat are the true ones.
    public static ClientShip drawnShip() {
        NvHelm helm = current;
        if (helm == null || helm.getStation() == null) {
            return null;
        }
        ClientShip ship = ClientFleet.byHandle(helm.getHandle());
        ShipRenderer.Built built = ship == null ? null : ShipRenderer.built(ship.handle());
        return built == null || built.getGpu().isEmpty() || ship.lastMove() == null ? null : ship;
    }

    // His seat is an entity the server moves, so it trails a predicted hull by the ping. He stands where the deck is.
    public static void seat(LocalPlayer player) {
        ClientShip ship = player.isPassenger() ? drawnShip() : null;
        if (ship == null) {
            return;
        }
        Vec3d stand = ship.pose().toWorld(current.getStation().getStand());
        Vec3 at = new Vec3(stand.getX(), stand.getY(), stand.getZ());
        if (at.distanceToSqr(player.position()) < MAX_SEAT_ERROR * MAX_SEAT_ERROR) {
            player.setPos(at.x, at.y, at.z);
        }
    }

    public static ClientShip steering() {
        LocalPlayer player = Minecraft.getInstance().player;
        return player != null && player.isPassenger() ? drawnShip() : null;
    }
}
