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

    // ------------------------------------------------------------------ animation
    public static final int MAX_FRAMES = 24, MAX_ANIM_SCALE = 8;

    /** Decoded shield: px holds `frames` stacked square frames of `size` pixels. */
    public record Decoded(int[] px, int size, int frames, int delayMs) {}

    /** Animated source: frames share one size; delay is per output frame. */
    public record Anim(java.util.List<BufferedImage> frames, int delayMs) {}

    /** Reads an animated GIF (composited, <= MAX_FRAMES frames, longest side <= 1024). Returns null if not animated. */
    public static Anim readGif(Path p) throws IOException {
        java.util.Iterator<javax.imageio.ImageReader> it = ImageIO.getImageReadersByFormatName("gif");
        if (!it.hasNext()) return null;
        javax.imageio.ImageReader reader = it.next();
        try (javax.imageio.stream.ImageInputStream in = ImageIO.createImageInputStream(p.toFile())) {
            reader.setInput(in, false, false);
            int n = reader.getNumImages(true);
            if (n < 2) return null;
            int W = 0, H = 0;
            try {
                org.w3c.dom.Node root = reader.getStreamMetadata().getAsTree("javax_imageio_gif_stream_1.0");
                for (org.w3c.dom.Node c = root.getFirstChild(); c != null; c = c.getNextSibling())
                    if (c.getNodeName().equals("LogicalScreenDescriptor")) {
                        W = Integer.parseInt(c.getAttributes().getNamedItem("logicalScreenWidth").getNodeValue());
                        H = Integer.parseInt(c.getAttributes().getNamedItem("logicalScreenHeight").getNodeValue());
                    }
            } catch (Exception ignored) {}
            if (W <= 0 || H <= 0) { BufferedImage f0 = reader.read(0); W = f0.getWidth(); H = f0.getHeight(); }
            double f = Math.min(1.0, 1024.0 / Math.max(W, H));
            int ow = Math.max(1, (int) Math.round(W * f)), oh = Math.max(1, (int) Math.round(H * f));
            int k = Math.min(n, MAX_FRAMES);
            boolean[] pick = new boolean[n];
            for (int i = 0; i < k; i++) pick[(int) ((long) i * n / k)] = true;
            BufferedImage canvas = new BufferedImage(W, H, BufferedImage.TYPE_INT_ARGB);
            java.util.List<BufferedImage> out = new java.util.ArrayList<>();
            long totalCs = 0;
            for (int i = 0; i < n; i++) {
                BufferedImage fr = reader.read(i);
                int left = 0, top = 0, disposal = 0, delay = 10;
                try {
                    org.w3c.dom.Node root = reader.getImageMetadata(i).getAsTree("javax_imageio_gif_image_1.0");
                    for (org.w3c.dom.Node c = root.getFirstChild(); c != null; c = c.getNextSibling()) {
                        if (c.getNodeName().equals("ImageDescriptor")) {
                            left = Integer.parseInt(c.getAttributes().getNamedItem("imageLeftPosition").getNodeValue());
                            top = Integer.parseInt(c.getAttributes().getNamedItem("imageTopPosition").getNodeValue());
                        } else if (c.getNodeName().equals("GraphicControlExtension")) {
                            String d = c.getAttributes().getNamedItem("disposalMethod").getNodeValue();
                            disposal = d.equals("restoreToBackgroundColor") ? 2 : d.equals("restoreToPrevious") ? 3 : 0;
                            delay = Integer.parseInt(c.getAttributes().getNamedItem("delayTime").getNodeValue());
                        }
                    }
                } catch (Exception ignored) {}
                totalCs += Math.max(delay, 2);
                BufferedImage prev = null;
                if (disposal == 3) { prev = new BufferedImage(W, H, BufferedImage.TYPE_INT_ARGB); prev.getGraphics().drawImage(canvas, 0, 0, null); }
                java.awt.Graphics2D g = canvas.createGraphics();
                g.drawImage(fr, left, top, null);
                g.dispose();
                if (pick[i]) {
                    BufferedImage sc = new BufferedImage(ow, oh, BufferedImage.TYPE_INT_ARGB);
                    java.awt.Graphics2D sg = sc.createGraphics();
                    sg.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                    sg.drawImage(canvas, 0, 0, ow, oh, null);
                    sg.dispose();
                    out.add(sc);
                }
                if (disposal == 2) {
                    java.awt.Graphics2D cg = canvas.createGraphics();
                    cg.setComposite(java.awt.AlphaComposite.Clear);
                    cg.fillRect(left, top, fr.getWidth(), fr.getHeight());
                    cg.dispose();
                } else if (disposal == 3 && prev != null) {
                    java.awt.Graphics2D cg = canvas.createGraphics();
                    cg.setComposite(java.awt.AlphaComposite.Src);
                    cg.drawImage(prev, 0, 0, null);
                    cg.dispose();
                }
            }
            int delayMs = (int) Math.max(50, Math.min(2000, totalCs * 10L / k));
            return new Anim(out, delayMs);
        } finally {
            reader.dispose();
        }
    }

    /** Builds the filmstrip PNG (frames stacked vertically; marker pixel in bottom-right of frame 0). */
    public static Object[] composeAnimatedForUpload(Anim a, double cx, double cy, double cw, Base base) throws IOException {
        int[][] opts = {{MAX_ANIM_SCALE, MAX_FRAMES}, {MAX_ANIM_SCALE, 12}, {4, MAX_FRAMES}, {4, 12}, {4, 6}};
        for (int[] o : opts) {
            int s = o[0], nf = Math.min(o[1], a.frames().size());
            int w = 64 * s;
            int[] strip = new int[w * w * nf];
            for (int i = 0; i < nf; i++) {
                BufferedImage fr = a.frames().get((int) ((long) i * a.frames().size() / nf));
                int[] px = compose(fr, cx, cy, cw, base, s);
                System.arraycopy(px, 0, strip, i * w * w, w * w);
            }
            int delay = (int) Math.min(65535L, (long) a.delayMs() * a.frames().size() / nf);
            strip[w * w - 1] = 0xFF000000 | nf << 16 | (delay >> 8 & 255) << 8 | (delay & 255);
            BufferedImage bi = new BufferedImage(w, w * nf, BufferedImage.TYPE_INT_ARGB);
            bi.setRGB(0, 0, w, w * nf, strip, 0, w);
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            ImageIO.write(bi, "png", bos);
            if (bos.size() <= MAX_UPLOAD_BYTES) return new Object[]{bos.toByteArray(), nf};
        }
        throw new IOException("Animation too large (over 2MB even when reduced)");
    }

    /** Decodes a shield PNG: static (square) or a filmstrip. Returns null if invalid. */
    public static Decoded decodeShield(byte[] png) {
        try (NativeImage img = NativeImage.read(png)) {
            int w = img.getWidth(), h = img.getHeight();
            if (w < 64 || w > 2048 || w % 64 != 0 || h % w != 0) return null;
            int n = h / w;
            if (n < 1 || n > MAX_FRAMES || (long) w * h > 8_400_000L && n > 1 || n == 1 && h != w) return null;
            int[] px = new int[w * h];
            for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) px[y * w + x] = img.getColorArgb(x, y) | 0xFF000000;
            int delay = 0;
            if (n > 1) {
                int m = px[w * w - 1];
                if ((m >> 16 & 255) != n) return null;
                delay = Math.max(40, (m >> 8 & 255) << 8 | (m & 255));
            }
            return new Decoded(px, w, n, delay);
        } catch (Exception e) {
            return null;
        }
    }
}
