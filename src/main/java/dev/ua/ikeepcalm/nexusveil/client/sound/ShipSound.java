package dev.ua.ikeepcalm.nexusveil.client.sound;

import dev.ua.ikeepcalm.nexusveil.client.ship.ClientFleet;
import dev.ua.ikeepcalm.nexusveil.client.ship.ClientShip;
import dev.ua.ikeepcalm.nexusveil.core.math.Vec3d;
import net.minecraft.client.resources.sounds.AbstractSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.resources.sounds.TickableSoundInstance;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundSource;

import java.util.function.Function;

// One sound fixed to a hull: it moves with her for as long as it plays, instead of hanging where it started.
public class ShipSound extends AbstractSoundInstance implements TickableSoundInstance {

    private final ClientShip ship;
    private final Function<ClientShip, Vec3d> place;
    private boolean stopped;

    public ShipSound(Identifier sound, SoundSource source, float volume, float pitch, ClientShip ship,
                     Function<ClientShip, Vec3d> place) {
        super(sound, source, SoundInstance.createUnseededRandom());
        this.ship = ship;
        this.place = place;
        this.volume = volume;
        this.pitch = pitch;
        move();
    }

    @Override
    public void tick() {
        if (ClientFleet.byHandle(this.ship.handle()) != this.ship) {
            this.stopped = true;
            return;
        }
        move();
    }

    private void move() {
        Vec3d at = this.place.apply(this.ship);
        this.x = at.getX();
        this.y = at.getY();
        this.z = at.getZ();
    }

    @Override
    public boolean isStopped() {
        return this.stopped;
    }
}
