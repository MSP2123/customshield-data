package com.mark.customshield;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.resource.Resource;
import net.minecraft.util.Identifier;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Optional;
import java.nio.file.Files;
import java.nio.file.Path;

/** Crops/resamples a user image into the replaceable area of the vanilla shield texture. */
public final class ShieldImageProcessor {
    /** Texture size = 64 * RESOLUTION_SCALE (16 -> 1024x1024). */
    public static final int RESOLUTION_SCALE = 16;
    public static final int MAX_UPLOAD_BYTES = 2 * 1024 * 1024;
    /** Replaceable wood area: pixels (2,2)..(11,21) inclusive. */
    public static final int AREA_X = 2, AREA_Y = 2, AREA_W = 10, AREA_H = 20;

    private ShieldImageProcessor() {}

    /** Base texture pixels (square, any size). */
    public record Base(int[] px, int size) {}

    /** Reads the CURRENTLY ACTIVE shield base texture (resource packs included) at its native size. Client thread only. */
    public static Base loadVanillaBase() {
        try {
            Optional<Resource> r = MinecraftClient.getInstance().getResourceManager()
                    .getResource(Identifier.ofVanilla("textures/entity/shield_base_nopattern.png"));
            if (r.isPresent()) {
                try (InputStream in = r.get().getInputStream(); NativeImage img = NativeImage.read(in)) {
                    int w = img.getWidth(), h = img.getHeight();
                    if (w == h && w >= 64 && w <= 4096 && w % 64 == 0) {
                        int[] px = new int[w * h];
                        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) px[y * w + x] = img.getColorArgb(x, y) | 0xFF000000;
                        return new Base(px, w);
                    }
                }
            }
        } catch (Exception e) {
            CustomShieldClient.LOGGER.warn("Could not read shield base texture", e);
        }
        int[] px = new int[64 * 64];
        java.util.Arrays.fill(px, 0xFF8B6B3E);
        return new Base(px, 64);
    }

    public static BufferedImage readSource(Path p) throws IOException {
        if (Files.size(p) > 200L * 1024 * 1024) throw new IOException("File too large");
        BufferedImage img = ImageIO.read(p.toFile());
        if (img == null) throw new IOException("Unsupported image format (use PNG/JPG/GIF/BMP)");
        return img;
    }

    /** Biggest centered 1:2 crop box (x, y, width) in source pixels. */
    public static double[] defaultCrop(int w, int h) {
        double cw = Math.min(w, h / 2.0);
        return new double[]{(w - cw) / 2.0, (h - 2 * cw) / 2.0, cw};
    }

    /** Builds the full (64*scale)^2 ARGB texture; area replaced by the crop (cx,cy,cw, height=2*cw). */
    public static int[] compose(BufferedImage src, double cx, double cy, double cw, Base base, int scale) {
        int n = 64 * scale;
        int[] out = new int[n * n];
        for (int y = 0; y < n; y++) {
            for (int x = 0; x < n; x++) out[y * n + x] = base.px()[(int) ((long) y * base.size() / n) * base.size() + (int) ((long) x * base.size() / n)] | 0xFF000000;
        }
        int dw = AREA_W * scale, dh = AREA_H * scale;
        int[] area = resample(src, cx, cy, cw, cw * 2, dw, dh);
        for (int y = 0; y < dh; y++)
            System.arraycopy(area, y * dw, out, (AREA_Y * scale + y) * n + AREA_X * scale, dw);
        return out;
    }

    /** Area-average (downscale) / bilinear (upscale) resample of a source rectangle, flattened and opaque. */
    public static int[] resample(BufferedImage src, double sx, double sy, double sw, double sh, int dw, int dh) {
        int x0 = Math.max(0, (int) Math.floor(sx)), y0 = Math.max(0, (int) Math.floor(sy));
        int x1 = Math.min(src.getWidth(), (int) Math.ceil(sx + sw)), y1 = Math.min(src.getHeight(), (int) Math.ceil(sy + sh));
        int bw = Math.max(1, x1 - x0), bh = Math.max(1, y1 - y0);
        int[] px = src.getRGB(x0, y0, bw, bh, null, 0, bw);
        for (int i = 0; i < px.length; i++) { // flatten transparency onto dark gray
            int a = px[i] >>> 24;
            if (a != 255) {
                int r = ((px[i] >> 16 & 255) * a + 0x30 * (255 - a)) / 255;
                int g = ((px[i] >> 8 & 255) * a + 0x30 * (255 - a)) / 255;
                int b = ((px[i] & 255) * a + 0x30 * (255 - a)) / 255;
                px[i] = 0xFF000000 | r << 16 | g << 8 | b;
            }
        }
        double fx = sw / dw, fy = sh / dh;
        int[] out = new int[dw * dh];
        for (int j = 0; j < dh; j++) {
            double ya = sy + j * fy, yb = ya + fy;
            for (int i = 0; i < dw; i++) {
                double xa = sx + i * fx, xb = xa + fx;
                if (fx <= 1 && fy <= 1) {
                    out[j * dw + i] = bilinear(px, bw, bh, (xa + xb) / 2 - x0 - 0.5, (ya + yb) / 2 - y0 - 0.5);
                    continue;
                }
                double r = 0, g = 0, b = 0, wsum = 0;
                for (int yy = (int) Math.floor(ya); yy < Math.ceil(yb); yy++) {
                    double wy = Math.min(yy + 1, yb) - Math.max(yy, ya);
                    int ry = Math.min(bh - 1, Math.max(0, yy - y0));
                    for (int xx = (int) Math.floor(xa); xx < Math.ceil(xb); xx++) {
                        double w = wy * (Math.min(xx + 1, xb) - Math.max(xx, xa));
                        int p = px[ry * bw + Math.min(bw - 1, Math.max(0, xx - x0))];
                        r += (p >> 16 & 255) * w; g += (p >> 8 & 255) * w; b += (p & 255) * w; wsum += w;
                    }
                }
                if (wsum <= 0) wsum = 1;
                out[j * dw + i] = 0xFF000000 | (int) Math.round(r / wsum) << 16 | (int) Math.round(g / wsum) << 8 | (int) Math.round(b / wsum);
            }
        }
        return out;
    }

    private static int bilinear(int[] px, int w, int h, double x, double y) {
        int xi = (int) Math.floor(x), yi = (int) Math.floor(y);
        double tx = x - xi, ty = y - yi;
        int c00 = at(px, w, h, xi, yi), c10 = at(px, w, h, xi + 1, yi), c01 = at(px, w, h, xi, yi + 1), c11 = at(px, w, h, xi + 1, yi + 1);
        int res = 0xFF000000;
        for (int s = 16; s >= 0; s -= 8) {
            double top = (c00 >> s & 255) * (1 - tx) + (c10 >> s & 255) * tx;
            double bot = (c01 >> s & 255) * (1 - tx) + (c11 >> s & 255) * tx;
            res |= (int) Math.round(top * (1 - ty) + bot * ty) << s;
        }
        return res;
    }

    private static int at(int[] px, int w, int h, int x, int y) {
        return px[Math.min(h - 1, Math.max(0, y)) * w + Math.min(w - 1, Math.max(0, x))];
    }

    public static byte[] encodePng(int[] argb, int size) throws IOException {
        BufferedImage bi = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        bi.setRGB(0, 0, size, size, argb, 0, size);
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        ImageIO.write(bi, "png", bos);
        return bos.toByteArray();
    }

    /** Encodes under the upload cap, lowering resolution if needed. Returns {png bytes, scale used as Integer}. */
    public static Object[] composeForUpload(BufferedImage src, double cx, double cy, double cw, Base vanilla) throws IOException {
        for (int s = RESOLUTION_SCALE; s >= 4; s /= 2) {
            int[] px = compose(src, cx, cy, cw, vanilla, s);
            byte[] png = encodePng(px, 64 * s);
            if (png.length <= MAX_UPLOAD_BYTES || s == 4) {
                if (png.length > MAX_UPLOAD_BYTES) throw new IOException("Image still over 2MB after downscaling");
                return new Object[]{png, s};
            }
        }
        throw new IOException("unreachable");
    }

    /** Decodes a PNG into ARGB pixels; returns null unless it is a valid square shield texture (64..2048, multiple of 64). */
    public static Object[] decodeShield(byte[] png) {
        try (NativeImage img = NativeImage.read(png)) {
            int w = img.getWidth(), h = img.getHeight();
            if (w != h || w < 64 || w > 2048 || w % 64 != 0) return null;
            int[] px = new int[w * h];
            for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) px[y * w + x] = img.getColorArgb(x, y) | 0xFF000000;
            return new Object[]{px, w};
        } catch (Exception e) {
            return null;
        }
    }
}
