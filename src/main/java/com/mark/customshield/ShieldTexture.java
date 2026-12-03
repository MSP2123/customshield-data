package com.mark.customshield;

import com.mojang.blaze3d.systems.GpuDevice;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.AddressMode;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.textures.TextureFormat;
import net.minecraft.client.texture.AbstractTexture;
import net.minecraft.client.texture.NativeImage;

/** Standalone, mipmapped shield texture (not in any atlas). Render thread only. Frames can be swapped for animation. */
public final class ShieldTexture extends AbstractTexture {
    private final int size, levels;

    public ShieldTexture(String label, int[] strip, int size) {
        this.size = size;
        int lv = 1;
        for (int s = size; s > 64 && lv < 5; s /= 2) lv++;
        this.levels = lv;
        GpuDevice dev = RenderSystem.getDevice();
        this.glTexture = dev.createTexture(label, 5, TextureFormat.RGBA8, size, size, 1, levels);
        this.glTextureView = dev.createTextureView(this.glTexture, 0, levels);
        this.sampler = RenderSystem.getSamplerCache().get(AddressMode.CLAMP_TO_EDGE, AddressMode.CLAMP_TO_EDGE, FilterMode.LINEAR, FilterMode.LINEAR, false);
        setFrame(strip, 0);
    }

    /** Uploads frame `frame` of a vertical filmstrip (or the only frame of a static image). */
    public void setFrame(int[] strip, int frame) {
        GpuDevice dev = RenderSystem.getDevice();
        int[] cur = java.util.Arrays.copyOfRange(strip, frame * size * size, (frame + 1) * size * size);
        int cs = size;
        for (int lvl = 0; lvl < levels; lvl++) {
            try (NativeImage img = new NativeImage(cs, cs, false)) {
                for (int y = 0; y < cs; y++) for (int x = 0; x < cs; x++) img.setColorArgb(x, y, cur[y * cs + x]);
                dev.createCommandEncoder().writeToTexture(this.glTexture, img, lvl, 0, 0, 0, cs, cs, 0, 0);
            }
            if (lvl + 1 < levels) {
                int ns = cs / 2;
                int[] next = new int[ns * ns];
                for (int y = 0; y < ns; y++) for (int x = 0; x < ns; x++) {
                    int a = cur[(2 * y) * cs + 2 * x], b = cur[(2 * y) * cs + 2 * x + 1];
                    int c = cur[(2 * y + 1) * cs + 2 * x], d = cur[(2 * y + 1) * cs + 2 * x + 1];
                    int res = 0xFF000000;
                    for (int s = 16; s >= 0; s -= 8)
                        res |= (((a >> s & 255) + (b >> s & 255) + (c >> s & 255) + (d >> s & 255) + 2) / 4) << s;
                    next[y * ns + x] = res;
                }
                cur = next;
                cs = ns;
            }
        }
    }
}
