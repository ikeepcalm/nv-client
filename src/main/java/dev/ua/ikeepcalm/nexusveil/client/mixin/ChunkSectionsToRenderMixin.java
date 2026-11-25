package dev.ua.ikeepcalm.nexusveil.client.mixin;

import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import dev.ua.ikeepcalm.nexusveil.client.render.ShipDrawPass;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.chunk.ChunkSectionsToRender;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// Both the classic and the OIT terrain paths come through renderLayers, inside a pass vanilla holds open.
@Mixin(ChunkSectionsToRender.class)
public abstract class ChunkSectionsToRenderMixin {

    @Shadow
    @Final
    private GpuBufferSlice terrainTransformUBO;

    @Inject(method = "renderLayers", at = @At("TAIL"))
    private void nexusveil$drawHulls(ChunkSectionLayer[] layers, GpuSampler sampler, RenderPass renderPass,
                                     GpuTextureView atlas, GpuTextureView lightmap,
                                     @Nullable RenderPipeline override, @Nullable RenderPipeline overrideMultidraw,
                                     CallbackInfo ci) {
        ShipDrawPass.draw(layers, renderPass, override, atlas, this.terrainTransformUBO);
    }
}
