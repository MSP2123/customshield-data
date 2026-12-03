package com.mark.customshield.mixin;

import com.mark.customshield.ShieldManager;
import com.mark.customshield.ShieldOwnerHolder;
import net.minecraft.client.item.ItemModelManager;
import net.minecraft.client.render.item.ItemRenderState;
import net.minecraft.client.render.item.model.SpecialItemModel;
import net.minecraft.client.render.item.model.special.ShieldModelRenderer;
import net.minecraft.client.render.item.model.special.SpecialModelRenderer;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemDisplayContext;
import net.minecraft.item.ItemStack;
import net.minecraft.util.HeldItemContext;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.UUID;

/** Records who owns a shield being turned into render state (held item context). */
@Mixin(SpecialItemModel.class)
public abstract class SpecialItemModelMixin {
    @Shadow @Final
    private SpecialModelRenderer<?> specialModelType;

    @Inject(method = "update", at = @At("TAIL"))
    private void customshield$owner(ItemRenderState state, ItemStack stack, ItemModelManager resolver, ItemDisplayContext ctx,
                                    ClientWorld world, HeldItemContext held, int seed, CallbackInfo ci) {
        if (!(this.specialModelType instanceof ShieldModelRenderer)) return;
        UUID owner = null;
        if (held != null) {
            LivingEntity e = held.getEntity();
            if (e instanceof PlayerEntity p) owner = p.getUuid();
        } else if (ctx == ItemDisplayContext.GUI) {
            owner = ShieldManager.selfUuid();
        }
        if (owner == null) return;
        ItemRenderStateAccessor acc = (ItemRenderStateAccessor) state;
        int n = acc.customshield$getLayerCount();
        if (n == 0) return;
        ((ShieldOwnerHolder) acc.customshield$getLayers()[n - 1]).customshield$setOwner(owner);
        state.addModelKey(ShieldManager.cacheKey(owner));
        if (ShieldManager.isAnimated(owner)) state.markAnimated();
        ShieldManager.resolve(owner); // start fetching early for rendered players
    }
}
