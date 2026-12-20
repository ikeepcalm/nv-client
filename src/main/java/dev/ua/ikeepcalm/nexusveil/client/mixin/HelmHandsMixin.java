package dev.ua.ikeepcalm.nexusveil.client.mixin;

import dev.ua.ikeepcalm.nexusveil.client.helm.HelmView;
import net.minecraft.client.renderer.FirstPersonHandsAndItemsRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// Both his hands are on the wheel, so neither the vanilla arm nor what he holds is drawn as well.
@Mixin(FirstPersonHandsAndItemsRenderer.class)
public class HelmHandsMixin {

    @Inject(method = "submitHandsWithItems", at = @At("HEAD"), cancellable = true)
    private void nexusveil$handsOnTheWheel(CallbackInfo callback) {
        if (HelmView.active()) {
            callback.cancel();
        }
    }
}
