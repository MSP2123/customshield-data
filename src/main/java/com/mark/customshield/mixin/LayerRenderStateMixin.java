package com.mark.customshield.mixin;

import com.mark.customshield.ShieldContext;
import com.mark.customshield.ShieldOwnerHolder;
import net.minecraft.client.render.command.OrderedRenderCommandQueue;
import net.minecraft.client.render.item.ItemRenderState;
import net.minecraft.client.util.math.MatrixStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.UUID;

@Mixin(ItemRenderState.LayerRenderState.class)
public abstract class LayerRenderStateMixin implements ShieldOwnerHolder {
    @Unique
    private UUID customshield$owner;

    @Override
    public UUID customshield$getOwner() { return customshield$owner; }

    @Override
    public void customshield$setOwner(UUID owner) { this.customshield$owner = owner; }

    @Inject(method = "clear", at = @At("HEAD"))
    private void customshield$clear(CallbackInfo ci) { this.customshield$owner = null; }

    @Inject(method = "render", at = @At("HEAD"))
    private void customshield$pre(MatrixStack m, OrderedRenderCommandQueue q, int l, int o, int s, CallbackInfo ci) {
        ShieldContext.current = this.customshield$owner;
    }

    @Inject(method = "render", at = @At("RETURN"))
    private void customshield$post(MatrixStack m, OrderedRenderCommandQueue q, int l, int o, int s, CallbackInfo ci) {
        ShieldContext.current = null;
    }
}
