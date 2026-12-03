package com.mark.customshield;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.Click;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.client.texture.NativeImageBackedTexture;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;

import java.awt.image.BufferedImage;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** Config screen: toggles, drag-and-drop image input, aspect-locked crop editor, apply+upload. */
public class ShieldConfigScreen extends Screen {
    private static final Identifier SRC_TEX = Identifier.of("customshield", "ui/source");
    private static final Identifier RES_TEX = Identifier.of("customshield", "ui/result");
    private static final int PREVIEW_MAX = 512, PS = 8; // preview source size, preview scale
    private static final int FRONT_W = 12 * PS, FRONT_H = 22 * PS;

    private final Screen parent;
    private ShieldImageProcessor.Anim anim; // non-null for animated GIFs
    private BufferedImage source;       // full-res
    private BufferedImage small;        // downscaled for preview/live result
    private double scale;               // small px per source px
    private double cx, cy, cw;          // crop in SOURCE coordinates; height = 2*cw
    private NativeImageBackedTexture srcTexture, resTexture;
    private ShieldImageProcessor.Base vanilla;
    private int imgX, imgY, imgW, imgH; // on-screen preview rect
    private int drag; // 0 none, 1 move, 2 resize
    private String local = "";

    public ShieldConfigScreen(Screen parent) {
        super(Text.literal("Custom Shield"));
        this.parent = parent;
    }

    private static boolean isMac() { return System.getProperty("os.name", "").toLowerCase().contains("mac"); }

    @Override
    protected void init() {
        if (vanilla == null) vanilla = ShieldImageProcessor.loadVanillaBase();
        ShieldConfig c = ShieldConfig.get();
        int cxm = width / 2, y = height - 78, bw = 150;
        addDrawableChild(ButtonWidget.builder(Text.literal("Custom shield: " + (c.enabled ? "ON" : "OFF")), b -> {
            c.enabled = !c.enabled; ShieldConfig.save(); clearAndInit();
        }).dimensions(cxm - bw - 2, y, bw, 20).build());
        addDrawableChild(ButtonWidget.builder(Text.literal("See others' shields: " + (c.showOthers ? "ON" : "OFF")), b -> {
            c.showOthers = !c.showOthers; ShieldConfig.save(); clearAndInit();
        }).dimensions(cxm + 2, y, bw, 20).build());
        y += 24;
        if (isMac()) {
            addDrawableChild(ButtonWidget.builder(Text.literal("Choose file (macOS)..."), b -> chooseFileMac())
                    .dimensions(cxm - bw - 2, y, bw, 20).build());
        }
        addDrawableChild(ButtonWidget.builder(Text.literal("Remove my shield"), b -> removeMine())
                .dimensions(isMac() ? cxm + 2 : cxm - bw / 2, y, bw, 20).build());
        y += 24;
        ButtonWidget apply = ButtonWidget.builder(Text.literal("Apply & Upload"), b -> apply())
                .dimensions(cxm - bw - 2, y, bw, 20).build();
        apply.active = source != null;
        addDrawableChild(apply);
        addDrawableChild(ButtonWidget.builder(Text.literal("Done"), b -> close()).dimensions(cxm + 2, y, bw, 20).build());
    }

    // ------------------------------------------------------------- loading

    @Override
    public void onFilesDropped(List<Path> paths) {
        if (!paths.isEmpty()) loadFile(paths.get(0));
    }

    private void loadFile(Path p) {
        ShieldManager.status = "Loading " + p.getFileName() + "...";
        Thread t = new Thread(() -> {
            try {
                ShieldImageProcessor.Anim a = p.getFileName().toString().toLowerCase().endsWith(".gif") ? ShieldImageProcessor.readGif(p) : null;
                BufferedImage img = a != null ? a.frames().get(0) : ShieldImageProcessor.readSource(p);
                MinecraftClient.getInstance().execute(() -> { anim = a; setSource(img); });
                ShieldManager.status = a != null ? "Animated GIF: " + a.frames().size() + " frames. Position the crop box, then Apply & Upload."
                        : "Position the crop box, then press Apply & Upload.";
            } catch (Exception e) {
                ShieldManager.status = "Could not load image: " + e.getMessage();
            }
        }, "CustomShield-Load");
        t.setDaemon(true);
        t.start();
    }

    private void chooseFileMac() {
        Thread t = new Thread(() -> {
            try {
                Process pr = new ProcessBuilder("osascript", "-e",
                        "POSIX path of (choose file of type {\"public.image\"} with prompt \"Choose an image for your shield\")")
                        .redirectErrorStream(false).start();
                String out;
                try (BufferedReader r = new BufferedReader(new InputStreamReader(pr.getInputStream()))) { out = r.readLine(); }
                pr.waitFor();
                if (out != null && !out.isBlank()) loadFile(Path.of(out.trim()));
            } catch (Exception e) {
                ShieldManager.status = "File chooser failed: " + e.getMessage();
            }
        }, "CustomShield-Choose");
        t.setDaemon(true);
        t.start();
    }

    private void setSource(BufferedImage img) {
        this.source = img;
        double f = Math.min(1.0, (double) PREVIEW_MAX / Math.max(img.getWidth(), img.getHeight()));
        int sw = Math.max(1, (int) Math.round(img.getWidth() * f)), sh = Math.max(1, (int) Math.round(img.getHeight() * f));
        int[] px = ShieldImageProcessor.resample(img, 0, 0, img.getWidth(), img.getHeight(), sw, sh);
        small = new BufferedImage(sw, sh, BufferedImage.TYPE_INT_RGB);
        small.setRGB(0, 0, sw, sh, px, 0, sw);
        scale = (double) sw / img.getWidth();
        NativeImage ni = new NativeImage(sw, sh, false);
        for (int y = 0; y < sh; y++) for (int x = 0; x < sw; x++) ni.setColorArgb(x, y, px[y * sw + x]);
        MinecraftClient mc = MinecraftClient.getInstance();
        mc.getTextureManager().destroyTexture(SRC_TEX);
        srcTexture = new NativeImageBackedTexture(() -> "customshield source", ni);
        mc.getTextureManager().registerTexture(SRC_TEX, srcTexture);
        if (resTexture == null) {
            resTexture = new NativeImageBackedTexture(() -> "customshield result", new NativeImage(FRONT_W, FRONT_H, false));
            mc.getTextureManager().registerTexture(RES_TEX, resTexture);
        }
        double[] d = ShieldImageProcessor.defaultCrop(img.getWidth(), img.getHeight());
        cx = d[0]; cy = d[1]; cw = d[2];
        updateResult();
        clearAndInit();
    }

    private void clampCrop() {
        double w = source.getWidth(), h = source.getHeight();
        cw = Math.max(5, Math.min(cw, Math.min(w, h / 2.0)));
        cx = Math.max(0, Math.min(cx, w - cw));
        cy = Math.max(0, Math.min(cy, h - 2 * cw));
    }

    private void updateResult() {
        if (source == null || resTexture == null) return;
        clampCrop();
        int[] full = ShieldImageProcessor.compose(small, cx * scale, cy * scale, cw * scale, vanilla, PS);
        int n = 64 * PS;
        NativeImage img = resTexture.getImage();
        if (img == null) return;
        for (int y = 0; y < FRONT_H; y++)
            for (int x = 0; x < FRONT_W; x++)
                img.setColorArgb(x, y, full[(PS + y) * n + PS + x]);
        resTexture.upload();
    }

    // ------------------------------------------------------------- actions

    private void apply() {
        if (source == null) return;
        clampCrop();
        final BufferedImage src = source;
        final ShieldImageProcessor.Anim a = anim;
        final double x = cx, y = cy, w = cw;
        final ShieldImageProcessor.Base van = vanilla;
        ShieldManager.status = "Rendering shield...";
        Thread t = new Thread(() -> {
            try {
                Object[] res = a != null ? ShieldImageProcessor.composeAnimatedForUpload(a, x, y, w, van)
                        : ShieldImageProcessor.composeForUpload(src, x, y, w, van);
                byte[] png = (byte[]) res[0];
                Files.createDirectories(ShieldConfig.DIR);
                Files.write(ShieldConfig.LOCAL_TEXTURE, png);
                ShieldImageProcessor.Decoded dec = ShieldImageProcessor.decodeShield(png);
                MinecraftClient.getInstance().execute(() -> ShieldManager.setLocal(dec));
                ShieldConfig cfg = ShieldConfig.get();
                cfg.enabled = true; cfg.pendingDelete = false; cfg.pendingUpload = true;
                ShieldConfig.save();
                ShieldManager.upload(png);
            } catch (Exception e) {
                ShieldManager.status = "Failed: " + e.getMessage();
            }
        }, "CustomShield-Apply");
        t.setDaemon(true);
        t.start();
    }

    private void removeMine() {
        try { Files.deleteIfExists(ShieldConfig.LOCAL_TEXTURE); } catch (Exception ignored) {}
        ShieldManager.clearLocal();
        ShieldConfig cfg = ShieldConfig.get();
        cfg.pendingUpload = false; cfg.pendingDelete = true;
        ShieldConfig.save();
        ShieldManager.status = "Removing...";
        ShieldManager.deleteRemote();
    }

    // ------------------------------------------------------------- rendering & input

    @Override
    public void render(DrawContext g, int mouseX, int mouseY, float delta) {
        super.render(g, mouseX, mouseY, delta);
        g.drawCenteredTextWithShadow(textRenderer, title, width / 2, 8, 0xFFFFFFFF);
        g.drawCenteredTextWithShadow(textRenderer, Text.literal(ShieldManager.status), width / 2, 22, 0xFFFFFF55);
        int top = 38, bottom = height - 86;
        int availH = bottom - top;
        if (source == null) {
            int bx = width / 2 - 140, by = top + Math.max(0, availH / 2 - 30);
            g.drawStrokedRectangle(bx, by, 280, 60, 0xFFAAAAAA);
            g.drawCenteredTextWithShadow(textRenderer, Text.literal("Drag & drop an image here"), width / 2, by + 18, 0xFFFFFFFF);
            g.drawCenteredTextWithShadow(textRenderer, Text.literal("(PNG / JPG / GIF / BMP, any size)"), width / 2, by + 32, 0xFFAAAAAA);
            if (!ShieldManager.hasToken())
                g.drawCenteredTextWithShadow(textRenderer, Text.literal("No upload token in this build: shield stays local."), width / 2, by + 70, 0xFFFF8888);
            return;
        }
        int maxW = width - FRONT_W - 70;
        double f = Math.min((double) maxW / small.getWidth(), (double) availH / small.getHeight());
        imgW = (int) (small.getWidth() * f); imgH = (int) (small.getHeight() * f);
        imgX = 20; imgY = top + (availH - imgH) / 2;
        g.drawTexturedQuad(SRC_TEX, imgX, imgY, imgX + imgW, imgY + imgH, 0f, 1f, 0f, 1f);
        double k = f * scale; // screen px per source px
        int bx0 = imgX + (int) (cx * k), by0 = imgY + (int) (cy * k), bx1 = imgX + (int) ((cx + cw) * k), by1 = imgY + (int) ((cy + 2 * cw) * k);
        int dim = 0xAA000000;
        g.fill(imgX, imgY, imgX + imgW, by0, dim);
        g.fill(imgX, by1, imgX + imgW, imgY + imgH, dim);
        g.fill(imgX, by0, bx0, by1, dim);
        g.fill(bx1, by0, imgX + imgW, by1, dim);
        g.drawStrokedRectangle(bx0, by0, bx1 - bx0, by1 - by0, 0xFFFFFFFF);
        g.fill(bx1 - 5, by1 - 5, bx1 + 1, by1 + 1, 0xFFFFFFFF);
        int rx = imgX + imgW + 30, ry = imgY + (imgH - FRONT_H) / 2;
        if (resTexture != null) g.drawTexturedQuad(RES_TEX, rx, ry, rx + FRONT_W, ry + FRONT_H, 0f, 1f, 0f, 1f);
        g.drawCenteredTextWithShadow(textRenderer, Text.literal("Result"), rx + FRONT_W / 2, ry - 12, 0xFFFFFFFF);
        g.drawCenteredTextWithShadow(textRenderer, Text.literal("Drag = move, scroll / corner = resize"), imgX + imgW / 2, imgY + imgH + 4, 0xFFAAAAAA);
    }

    private double toSourceX(double mx) { return (mx - imgX) / ((double) imgW / source.getWidth()); }
    private double toSourceY(double my) { return (my - imgY) / ((double) imgH / source.getHeight()); }

    @Override
    public boolean mouseClicked(Click click, boolean doubled) {
        if (super.mouseClicked(click, doubled)) return true;
        if (source == null || click.button() != 0) return false;
        double sx = toSourceX(click.x()), sy = toSourceY(click.y());
        double k = (double) imgW / source.getWidth();
        if (Math.abs(sx - (cx + cw)) * k < 8 && Math.abs(sy - (cy + 2 * cw)) * k < 8) { drag = 2; return true; }
        if (sx >= cx && sx <= cx + cw && sy >= cy && sy <= cy + 2 * cw) { drag = 1; return true; }
        // click elsewhere in image: recenter box there
        if (sx >= 0 && sy >= 0 && sx <= source.getWidth() && sy <= source.getHeight()) {
            cx = sx - cw / 2; cy = sy - cw; drag = 1; updateResult(); return true;
        }
        return false;
    }

    @Override
    public boolean mouseDragged(Click click, double dx, double dy) {
        if (source != null && drag != 0) {
            double k = (double) imgW / source.getWidth();
            if (drag == 1) { cx += dx / k; cy += dy / k; }
            else {
                double nw = Math.max(dx / k, dy / k / 2);
                cw += nw;
            }
            updateResult();
            return true;
        }
        return super.mouseDragged(click, dx, dy);
    }

    @Override
    public boolean mouseReleased(Click click) {
        drag = 0;
        return super.mouseReleased(click);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double h, double v) {
        if (source != null && v != 0) {
            double oldCw = cw, mcx = cx + cw / 2, mcy = cy + cw;
            cw *= v > 0 ? 0.92 : 1 / 0.92;
            cx = mcx - cw / 2; cy = mcy - cw;
            if (oldCw != cw) updateResult();
            return true;
        }
        return super.mouseScrolled(mx, my, h, v);
    }

    @Override
    public void close() {
        ShieldConfig.save();
        MinecraftClient mc = MinecraftClient.getInstance();
        if (srcTexture != null) mc.getTextureManager().destroyTexture(SRC_TEX);
        if (resTexture != null) mc.getTextureManager().destroyTexture(RES_TEX);
        srcTexture = null; resTexture = null;
        mc.setScreen(parent);
    }
}
