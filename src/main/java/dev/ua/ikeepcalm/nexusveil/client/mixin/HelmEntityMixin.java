package dev.ua.ikeepcalm.nexusveil.client.mixin;

import dev.ua.ikeepcalm.nexusveil.client.helm.HelmView;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(EntityRenderDispatcher.class)
public class HelmEntityMixin {

    @Inject(method = "shouldRender", at = @At("HEAD"), cancellable = true)
    private void nexusveil$replacedByHelmView(Entity entity, Frustum culler, double camX, double camY, double camZ,
                                              float partialTicks, CallbackInfoReturnable<Boolean> callback) {
        if (HelmView.replaces(entity)) {
            callback.setReturnValue(false);
        }
    }
}
