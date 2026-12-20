package dev.ua.ikeepcalm.nexusveil.client.helm;

import dev.ua.ikeepcalm.nexusveil.client.NvLog;
import dev.ua.ikeepcalm.nexusveil.client.net.NvNetworking;
import dev.ua.ikeepcalm.nexusveil.client.ship.ClientFleet;
import dev.ua.ikeepcalm.nexusveil.client.ship.ClientShip;
import dev.ua.ikeepcalm.nexusveil.core.net.NvHelm;
import dev.ua.ikeepcalm.nexusveil.core.ship.BowHeading;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

// Replaces the boss bar and action bar a vanilla helmsman reads. It sits above the action bar, so messages still show.
public class HelmHud {

    private static final int HALF_TAPE = 60;
    private static final int TAPE_HEIGHT = 14;
    private static final int ABOVE_BOTTOM = 112;
    private static final double TAPE_DEGREES = 60.0;
    private static final int PANEL = 0x90000000;
    private static final int TICK = 0xFF9AA0A6;
    private static final int WHITE = 0xFFFFFFFF;
    private static final int GREY = 0xFFB8BEC4;
    private static final int WIND = 0xFF7FD4FF;
    private static final int GOLD = 0xFFFFC83D;
    private static final int GREEN = 0xFF6FD66F;
    private static final int RED = 0xFFFF6B5E;
    private static final int TRACK = 0xFF2E3338;
    private static final double GOOD_POINT = 0.6;

    private HelmHud() {
    }

    public static void render(GuiGraphicsExtractor graphics) {
        NvHelm helm = ClientHelm.current();
        if (helm == null) {
            return;
        }
        try {
            draw(graphics, Minecraft.getInstance().font, helm);
        } catch (RuntimeException e) {
            // The server stopped sending its own readout when this client joined, so give the whole path back.
            NvLog.LOG.error("The sailing display failed", e);
            ClientHelm.clear();
            NvNetworking.stand("the sailing display failed");
        }
    }

    private static void draw(GuiGraphicsExtractor graphics, Font font, NvHelm helm) {
        int centre = graphics.guiWidth() / 2;
        int top = graphics.guiHeight() - ABOVE_BOTTOM;
        tape(graphics, font, helm, centre, top);
        rudder(graphics, helm, centre, top + TAPE_HEIGHT + 3);
        sails(graphics, font, helm, centre - HALF_TAPE - 5, top);
        speed(graphics, font, helm, centre + HALF_TAPE + 5, top);
        status(graphics, font, helm, centre, top + TAPE_HEIGHT + 11);
    }

    private static void tape(GuiGraphicsExtractor graphics, Font font, NvHelm helm, int centre, int top) {
        double heading = BowHeading.compassDegrees(headingRadians(helm));
        graphics.fill(centre - HALF_TAPE, top, centre + HALF_TAPE, top + TAPE_HEIGHT, PANEL);
        for (int bearing = 0; bearing < 360; bearing += 15) {
            double off = offset(bearing, heading);
            if (Math.abs(off) > TAPE_DEGREES - 4.0) {
                continue;
            }
            int x = centre + pixels(off);
            if (bearing % 45 == 0) {
                graphics.centeredText(font, BowHeading.compassPoint(Math.toRadians(bearing - 90)), x, top + 3,
                        bearing % 90 == 0 ? WHITE : GREY);
            } else {
                graphics.fill(x, top + TAPE_HEIGHT - 4, x + 1, top + TAPE_HEIGHT, TICK);
            }
        }
        if (!Float.isNaN(helm.getHeld())) {
            int x = centre + pixels(clamped(BowHeading.compassDegrees(helm.getHeld()), heading));
            graphics.fill(x - 1, top, x + 2, top + 2, GOLD);
            graphics.fill(x - 1, top + TAPE_HEIGHT - 2, x + 2, top + TAPE_HEIGHT, GOLD);
        }
        if (!helm.getRelativeWind().equals("calm")) {
            arrow(graphics, centre + pixels(clamped(BowHeading.compassDegrees(helm.getWindFrom()), heading)), top - 4);
        }
        graphics.fill(centre, top, centre + 1, top + 3, WHITE);
        graphics.fill(centre, top + TAPE_HEIGHT - 3, centre + 1, top + TAPE_HEIGHT, WHITE);
    }

    // Points down at the bearing the wind comes from; held at the tape's end when that is behind her.
    private static void arrow(GuiGraphicsExtractor graphics, int x, int y) {
        for (int row = 0; row < 4; row++) {
            graphics.fill(x - 3 + row, y + row, x + 4 - row, y + row + 1, WIND);
        }
    }

    private static void rudder(GuiGraphicsExtractor graphics, NvHelm helm, int centre, int y) {
        graphics.fill(centre - HALF_TAPE, y, centre + HALF_TAPE, y + 4, TRACK);
        int reach = Math.round(Math.clamp(helm.getRudder(), -1f, 1f) * (HALF_TAPE - 2));
        graphics.fill(Math.min(centre, centre + reach), y + 1, Math.max(centre, centre + reach) + 1, y + 3, GREY);
        graphics.fill(centre + reach - 1, y - 1, centre + reach + 2, y + 5, WHITE);
    }

    private static void sails(GuiGraphicsExtractor graphics, Font font, NvHelm helm, int right, int top) {
        int height = TAPE_HEIGHT + 7;
        int filled = Math.round(height * Math.clamp(helm.getTrim(), 0f, 1f));
        graphics.fill(right - 5, top, right, top + height, TRACK);
        graphics.fill(right - 5, top + height - filled, right, top + height, helm.getPoint() < GOOD_POINT ? GOLD : GREEN);
        graphics.fill(right - 72, top - 1, right - 5, top + height, PANEL);
        rightText(graphics, font, "Sails " + percent(helm.getTrim()), right - 8, top + 1, WHITE);
        rightText(graphics, font, "Drive " + percent(helm.getDrive()), right - 8, top + 12, GREY);
    }

    private static void speed(GuiGraphicsExtractor graphics, Font font, NvHelm helm, int left, int top) {
        float fraction = helm.getSpeedCap() <= 0f ? 0f : Math.clamp(helm.getSpeed() / helm.getSpeedCap(), 0f, 1f);
        graphics.fill(left - 2, top - 1, left + 88, top + TAPE_HEIGHT + 7, PANEL);
        graphics.text(font, String.format(Locale.ROOT, "%.1f blocks/s", helm.getSpeed() * 20f), left, top + 1, WHITE);
        graphics.fill(left, top + 12, left + 48, top + 15, TRACK);
        graphics.fill(left, top + 12, left + Math.round(48 * fraction), top + 15, helm.isBraced() ? WIND : GREEN);
        if (helm.isBraced()) {
            graphics.text(font, "Braced", left + 52, top + 11, WIND);
        }
    }

    private static void status(GuiGraphicsExtractor graphics, Font font, NvHelm helm, int centre, int y) {
        List<Line> lines = lines(helm);
        if (lines.isEmpty()) {
            return;
        }
        int width = -8;
        for (Line line : lines) {
            width += font.width(line.text) + 8;
        }
        int x = centre - width / 2;
        graphics.fill(x - 3, y - 2, x + width + 3, y + 10, PANEL);
        for (Line line : lines) {
            graphics.text(font, line.text, x, y, line.colour);
            x += font.width(line.text) + 8;
        }
    }

    private static class Line {
        private final String text;
        private final int colour;

        private Line(String text, int colour) {
            this.text = text;
            this.colour = colour;
        }
    }

    // Trouble first, and never more than two, so what needs doing is not lost in a row of readings.
    private static List<Line> lines(NvHelm helm) {
        List<Line> lines = new ArrayList<>();
        if (helm.getFlooded() > 0.01f) {
            lines.add(new Line("Hold " + percent(helm.getFlooded()) + " flooded", RED));
        }
        if (helm.getState() == NvHelm.State.ANCHORED) {
            lines.add(new Line("Anchor down: Space raises it", GOLD));
        } else if (helm.getState() == NvHelm.State.SETTLING) {
            lines.add(new Line("Lowering to water", GREY));
        }
        if (helm.isGhost()) {
            lines.add(new Line("Ghost ship: Space up, Sprint down", GREEN));
        }
        if (helm.getRigging() < 1f) {
            lines.add(new Line("Rigging " + percent(helm.getRigging()) + ": mend with string", RED));
        }
        if (!helm.getAdvice().isEmpty() && helm.getState() == NvHelm.State.SAILING) {
            lines.add(new Line(helm.getAdvice(), GOLD));
        }
        if (!Float.isNaN(helm.getHeld())) {
            lines.add(new Line("Holding %03d°".formatted(
                    Math.round(BowHeading.compassDegrees(helm.getHeld())) % 360), GOLD));
        }
        if (lines.isEmpty() && !helm.getRelativeWind().isEmpty()) {
            String wind = helm.getRelativeWind();
            lines.add(new Line(wind.substring(0, 1).toUpperCase(Locale.ROOT) + wind.substring(1), WIND));
        }
        return lines.size() > 2 ? lines.subList(0, 2) : lines;
    }

    // From the hull this client draws when it has her, so the compass turns as smoothly as the deck does.
    private static double headingRadians(NvHelm helm) {
        ClientShip ship = ClientFleet.byHandle(helm.getHandle());
        if (ship == null || ship.lastMove() == null) {
            return helm.getHeading();
        }
        float partial = Minecraft.getInstance().getDeltaTracker().getGameTimeDeltaPartialTick(true);
        return ship.renderPose(partial).getTransform().getYawRadians() + ship.bow();
    }

    private static double offset(double bearing, double heading) {
        return ((bearing - heading + 540.0) % 360.0 + 360.0) % 360.0 - 180.0;
    }

    private static double clamped(double bearing, double heading) {
        return Math.clamp(offset(bearing, heading), -TAPE_DEGREES + 3.0, TAPE_DEGREES - 3.0);
    }

    private static int pixels(double degrees) {
        return (int) Math.round(degrees / TAPE_DEGREES * HALF_TAPE);
    }

    private static String percent(float fraction) {
        return Math.round(fraction * 100f) + "%";
    }

    private static void rightText(GuiGraphicsExtractor graphics, Font font, String text, int right, int y, int colour) {
        graphics.text(font, text, right - font.width(text), y, colour);
    }
}
