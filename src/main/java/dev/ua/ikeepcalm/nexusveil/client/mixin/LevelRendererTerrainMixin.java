package dev.ua.ikeepcalm.nexusveil.client.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import dev.ua.ikeepcalm.nexusveil.client.render.ShipDrawPass;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.chunk.ChunkSectionLayerGroup;
import net.minecraft.client.renderer.chunk.ChunkSectionsToRender;
import net.minecraft.client.renderer.oit.OitStage;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

// The call site, not ChunkSectionsToRender: Sodium returns its own subclass that overrides renderGroup and never reaches
// vanilla's renderLayers, so a hook inside the class silently never runs and the hull is announced but never drawn.
@Mixin(LevelRenderer.class)
public abstract class LevelRendererTerrainMixin {

    @WrapOperation(method = {"executeSolid", "executeClassicTransparency"}, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/chunk/ChunkSectionsToRender;renderGroup(Lnet/minecraft/client/renderer/chunk/ChunkSectionLayerGroup;Lcom/mojang/renderpearl/api/commands/RenderPass;Lcom/mojang/renderpearl/api/textures/GpuSampler;Lcom/mojang/renderpearl/api/textures/GpuTextureView;Lnet/minecraft/client/renderer/chunk/ChunkSectionsToRender$ImprovedFogTextures;ZZ)V"))
    private void nexusveil$drawHulls(ChunkSectionsToRender sections, ChunkSectionLayerGroup group, RenderPass pass,
                                     GpuSampler sampler, GpuTextureView atlas,
                                     ChunkSectionsToRender.@Nullable ImprovedFogTextures fog, boolean wireframe,
                                     boolean waterMask, Operation<Void> original) {
        original.call(sections, group, pass, sampler, atlas, fog, wireframe, waterMask);
        boolean improvedFog = fog != null;
        ShipDrawPass.draw(group.layers(), pass, sampler, atlas,
                ((ChunkSectionsToRenderAccessor) sections).nexusveil$terrain(),
                new ShipDrawPass.Flags(improvedFog, improvedFog && fog.cloudsView() != null, wireframe, null, waterMask));
    }

    // Improved transparency draws translucent terrain in its own pass, once per OIT stage, through renderLayers rather
    // than renderGroup, so a hull's glass needs this second hook. Optional on purpose: if another renderer replaces
    // executeOit, the cost is glass missing under one graphics setting, not a game that will not start.
    @WrapOperation(method = "executeOit", require = 0, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/chunk/ChunkSectionsToRender;renderLayers([Lnet/minecraft/client/renderer/chunk/ChunkSectionLayer;Lcom/mojang/renderpearl/api/textures/GpuSampler;Lcom/mojang/renderpearl/api/commands/RenderPass;Lcom/mojang/renderpearl/api/textures/GpuTextureView;Lcom/mojang/renderpearl/api/textures/GpuTextureView;Lnet/minecraft/client/renderer/chunk/ChunkSectionsToRender$ImprovedFogTextures;ZLnet/minecraft/client/renderer/oit/OitStage;Z)V"))
    private void nexusveil$drawHullsOit(ChunkSectionsToRender sections, ChunkSectionLayer[] layers, GpuSampler sampler,
                                        RenderPass pass, GpuTextureView atlas, GpuTextureView lightmap,
                                        ChunkSectionsToRender.@Nullable ImprovedFogTextures fog, boolean wireframe,
                                        @Nullable OitStage stage, boolean waterMask, Operation<Void> original) {
        original.call(sections, layers, sampler, pass, atlas, lightmap, fog, wireframe, stage, waterMask);
        boolean improvedFog = fog != null;
        ShipDrawPass.draw(layers, pass, sampler, atlas,
                ((ChunkSectionsToRenderAccessor) sections).nexusveil$terrain(),
                new ShipDrawPass.Flags(improvedFog, improvedFog && fog.cloudsView() != null, wireframe, stage, waterMask));
    }
}
