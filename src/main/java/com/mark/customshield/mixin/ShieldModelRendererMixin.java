package com.mark.customshield.mixin;

import com.mark.customshield.ShieldContext;
import com.mark.customshield.ShieldManager;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.command.OrderedRenderCommandQueue;
import net.minecraft.client.render.entity.model.ShieldEntityModel;
import net.minecraft.client.render.item.model.special.ShieldModelRenderer;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.component.ComponentMap;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.BannerPatternsComponent;
import net.minecraft.item.ItemDisplayContext;
import net.minecraft.util.Identifier;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.UUID;

/** Replaces the base no-pattern shield rendering with a per-player standalone texture. */
@Mixin(ShieldModelRenderer.class)
public abstract class ShieldModelRendererMixin {
    @Shadow @Final
    private ShieldEntityModel model;

    @Inject(method = "render(Lnet/minecraft/component/ComponentMap;Lnet/minecraft/item/ItemDisplayContext;Lnet/minecraft/client/util/math/MatrixStack;Lnet/minecraft/client/render/command/OrderedRenderCommandQueue;IIZI)V",
            at = @At("HEAD"), cancellable = true)
    private void customshield$render(ComponentMap data, ItemDisplayContext ctx, MatrixStack matrices, OrderedRenderCommandQueue queue,
                                     int light, int overlay, boolean glint, int k, CallbackInfo ci) {
        UUID owner = ShieldContext.current;
        if (owner == null) return;
        BannerPatternsComponent patterns = data != null
                ? data.getOrDefault(DataComponentTypes.BANNER_PATTERNS, BannerPatternsComponent.DEFAULT)
                : BannerPatternsComponent.DEFAULT;
        boolean patterned = !patterns.layers().isEmpty() || (data != null && data.get(DataComponentTypes.BASE_COLOR) != null);
        if (patterned) return; // banner shields stay vanilla
        Identifier tex = ShieldManager.resolve(owner);
        if (tex == null) return;
        matrices.push();
        matrices.scale(1.0F, -1.0F, -1.0F);
        RenderLayer layer = this.model.getLayer(tex);
        queue.submitModelPart(this.model.getHandle(), matrices, layer, light, overlay, null, false, false, -1, null, k);
        queue.submitModelPart(this.model.getPlate(), matrices, layer, light, overlay, null, false, glint, -1, null, k);
        matrices.pop();
        ci.cancel();
    }
}
