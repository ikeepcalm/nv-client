package dev.ua.ikeepcalm.nexusveil.client.collision;

import dev.ua.ikeepcalm.nexusveil.client.NvLog;
import dev.ua.ikeepcalm.nexusveil.client.net.NvNetworking;
import dev.ua.ikeepcalm.nexusveil.client.ship.ClientFleet;
import dev.ua.ikeepcalm.nexusveil.client.ship.ClientShip;
import dev.ua.ikeepcalm.nexusveil.core.math.Vec3d;
import dev.ua.ikeepcalm.nexusveil.core.net.NvAboard;
import dev.ua.ikeepcalm.nexusveil.core.net.NvCorrect;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;

// D-071: aboard a hull this client draws, the player's truth is a position in the hull's yaw-only frame.
public class ShipClaim {

    private static long sent;
    private static long corrections;
    private static String lastCorrection;
    private static Vec3d lastLocal;

    private ShipClaim() {
    }

    public static void tick() {
        LocalPlayer player = Minecraft.getInstance().player;
        ClientShip ship = player == null ? null : ShipCarry.aboard(player);
        if (ship == null || ship.lastMove() == null) {
            lastLocal = null;
            return;
        }
        // Yaw-only, as the server's ShipTransform is (D-008): heel is the render's, not the deck's.
        Vec3d local = ship.transform().toLocal(new Vec3d(player.getX(), player.getY(), player.getZ()));
        NvNetworking.aboard(new NvAboard(ship.handle(), ship.poseTick(), local,
                player.getYRot(), player.getXRot(), flags(player)));
        lastLocal = local;
        sent++;
    }

    public static void correct(NvCorrect correction) {
        corrections++;
        lastCorrection = correction.getRule();
        if (correction.isRevoked()) {
            // Keep the welcome: the server may restore this session, and it re-announces every hull when it does.
            ClientFleet.clear();
            lastLocal = null;
            NvLog.LOG.warn("The server put this client back on the vanilla path: {}", correction.getRule());
            tell("NexusVeil: the server is drawing ships for you again (" + correction.getRule() + ").");
            return;
        }
        LocalPlayer player = Minecraft.getInstance().player;
        ClientShip ship = ClientFleet.byHandle(correction.getHandle());
        if (player == null || ship == null) {
            return;
        }
        Vec3d world = ship.transform().toWorld(correction.getLocal());
        player.setPos(world.getX(), world.getY(), world.getZ());
        player.setDeltaMovement(Vec3.ZERO);
        NvLog.LOG.info("Server refused a claimed deck position ({}), put back at {}", correction.getRule(),
                correction.getLocal());
    }

    public static long sent() {
        return sent;
    }

    public static long corrections() {
        return corrections;
    }

    public static String lastCorrection() {
        return lastCorrection;
    }

    public static Vec3d lastLocal() {
        return lastLocal;
    }

    public static void reset() {
        sent = 0;
        corrections = 0;
        lastCorrection = null;
        lastLocal = null;
    }

    private static int flags(LocalPlayer player) {
        int flags = 0;
        if (player.onGround()) {
            flags |= NvAboard.FLAG_ON_DECK;
        }
        if (player.isShiftKeyDown()) {
            flags |= NvAboard.FLAG_SNEAKING;
        }
        if (Minecraft.getInstance().options.keyJump.isDown()) {
            flags |= NvAboard.FLAG_JUMPING;
        }
        if (player.onClimbable()) {
            flags |= NvAboard.FLAG_CLIMBING;
        }
        return flags;
    }

    private static void tell(String message) {
        LocalPlayer player = Minecraft.getInstance().player;
        if (player != null) {
            player.sendSystemMessage(Component.literal(message));
        }
    }
}
