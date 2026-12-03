package com.mark.customshield;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.client.MinecraftClient;
import net.minecraft.util.Identifier;

import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;

/** Per-player shield textures: fetch from GitHub raw, cache, and upload own shield via the Contents API. */
public final class ShieldManager {
    public static final String OWNER = "MSP2123", REPO = "customshield-data", BRANCH = "main";
    private static final String RAW = "https://raw.githubusercontent.com/" + OWNER + "/" + REPO + "/" + BRANCH + "/shields/";
    private static final String API = "https://api.github.com/repos/" + OWNER + "/" + REPO + "/contents/shields/";
    private static final long RECHECK_MS = 5 * 60_000L, RETRY_MS = 60_000L;
    private static final int MAX_DOWNLOAD = 4 * 1024 * 1024;

    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL).build();
    private static final Executor POOL = Executors.newFixedThreadPool(3, r -> {
        Thread t = new Thread(r, "CustomShield-IO");
        t.setDaemon(true);
        return t;
    });
    private static final Semaphore FETCHES = new Semaphore(4);

    private static final class Entry {
        volatile Identifier tex; // null => vanilla
        volatile long lastCheck;
        volatile boolean inFlight;
        volatile String etag;
        volatile long version;
        volatile int[] strip; volatile int frames = 1, delay = 100, shown;
        volatile ShieldTexture texture;
        volatile boolean localOverride; // own texture set locally; don't let a stale CDN copy replace it
    }

    private static final Map<UUID, Entry> CACHE = new ConcurrentHashMap<>();
    public static volatile String status = "Ready.";
    private static String token;

    private ShieldManager() {}

    public static UUID selfUuid() {
        return MinecraftClient.getInstance().getSession().getUuidOrNull();
    }

    public static boolean hasToken() {
        return !token().isEmpty();
    }

    private static synchronized String token() {
        if (token == null) {
            token = "";
            try (InputStream in = ShieldManager.class.getResourceAsStream("/customshield-secrets.properties")) {
                if (in != null) {
                    Properties p = new Properties();
                    p.load(in);
                    token = p.getProperty("github.token", "").trim();
                }
            } catch (Exception ignored) {}
        }
        return token;
    }

    private static Identifier idFor(UUID u) {
        return Identifier.of("customshield", "shield/" + u);
    }

    /** Cache key part for GUI item caching. */
    public static Object cacheKey(UUID u) {
        Entry e = CACHE.get(u);
        return java.util.List.of(u, e == null ? 0L : e.version, e != null && e.tex != null && isActive(u), e == null ? 0 : e.shown);
    }

    public static boolean isAnimated(UUID u) {
        Entry e = CACHE.get(u);
        return e != null && e.frames > 1 && e.tex != null && isActive(u);
    }

    private static boolean isActive(UUID u) {
        UUID self = selfUuid();
        ShieldConfig c = ShieldConfig.get();
        return u.equals(self) ? c.enabled : c.showOthers;
    }

    /** Called on the render thread for each rendered shield owner. Returns the texture or null for vanilla. */
    public static Identifier resolve(UUID u) {
        if (u == null || !isActive(u)) return null;
        Entry e = CACHE.computeIfAbsent(u, k -> new Entry());
        long now = System.currentTimeMillis();
        if (!e.inFlight && !e.localOverride && now - e.lastCheck > RECHECK_MS) fetch(u, e);
        else if (!e.inFlight && e.localOverride && now - e.lastCheck > RECHECK_MS) e.lastCheck = now;
        int[] strip = e.strip;
        ShieldTexture t = e.texture;
        if (strip != null && t != null && e.frames > 1) {
            int f = (int) ((now / e.delay) % e.frames);
            if (f != e.shown) { t.setFrame(strip, f); e.shown = f; }
        }
        return e.tex;
    }

    private static void fetch(UUID u, Entry e) {
        e.inFlight = true;
        e.lastCheck = System.currentTimeMillis() - (RECHECK_MS - RETRY_MS); // on failure retry after RETRY_MS
        POOL.execute(() -> {
            try {
                FETCHES.acquire();
                try {
                    HttpRequest.Builder rb = HttpRequest.newBuilder(URI.create(RAW + u + ".png"))
                            .timeout(Duration.ofSeconds(15)).header("User-Agent", "CustomShieldMod");
                    if (e.etag != null && e.tex != null) rb.header("If-None-Match", e.etag);
                    HttpResponse<byte[]> r = HTTP.send(rb.GET().build(), HttpResponse.BodyHandlers.ofByteArray());
                    int code = r.statusCode();
                    if (code == 200 && r.body().length <= MAX_DOWNLOAD) {
                        ShieldImageProcessor.Decoded dec = ShieldImageProcessor.decodeShield(r.body());
                        String etag = r.headers().firstValue("ETag").orElse(null);
                        install(u, e, dec, etag);
                        e.lastCheck = System.currentTimeMillis();
                    } else if (code == 304) {
                        e.lastCheck = System.currentTimeMillis();
                    } else if (code == 404) {
                        install(u, e, null, null);
                        e.lastCheck = System.currentTimeMillis();
                    }
                } finally {
                    FETCHES.release();
                }
            } catch (Exception ex) {
                CustomShieldClient.LOGGER.debug("Fetch failed for {}: {}", u, ex.toString());
            } finally {
                e.inFlight = false;
            }
        });
    }

    /** Registers (or clears, when pixels == null) the texture on the render thread. */
    private static void install(UUID u, Entry e, ShieldImageProcessor.Decoded d, String etag) {
        MinecraftClient mc = MinecraftClient.getInstance();
        mc.execute(() -> {
            Identifier id = idFor(u);
            if (e.tex != null) mc.getTextureManager().destroyTexture(id);
            if (d != null) {
                ShieldTexture t = new ShieldTexture("customshield/" + u, d.px(), d.size());
                mc.getTextureManager().registerTexture(id, t);
                e.texture = t; e.strip = d.frames() > 1 ? d.px() : null;
                e.frames = d.frames(); e.delay = Math.max(40, d.delayMs()); e.shown = 0;
                e.tex = id;
            } else {
                e.tex = null; e.texture = null; e.strip = null; e.frames = 1;
            }
            e.etag = etag;
            e.version++;
        });
    }

    /** Sets my own texture immediately (no waiting for GitHub). */
    public static void setLocal(ShieldImageProcessor.Decoded d) {
        UUID self = selfUuid();
        if (self == null) return;
        Entry e = CACHE.computeIfAbsent(self, k -> new Entry());
        e.localOverride = true;
        e.lastCheck = System.currentTimeMillis();
        install(self, e, d, null);
    }

    public static void clearLocal() {
        UUID self = selfUuid();
        if (self == null) return;
        Entry e = CACHE.computeIfAbsent(self, k -> new Entry());
        e.localOverride = true;
        e.lastCheck = System.currentTimeMillis();
        install(self, e, null, null);
    }

    /** Loads my saved texture from disk at startup. */
    public static void loadLocalFromDisk() {
        try {
            if (!Files.exists(ShieldConfig.LOCAL_TEXTURE) || selfUuid() == null) return;
            ShieldImageProcessor.Decoded dec = ShieldImageProcessor.decodeShield(Files.readAllBytes(ShieldConfig.LOCAL_TEXTURE));
            if (dec != null) setLocal(dec);
        } catch (Exception ex) {
            CustomShieldClient.LOGGER.warn("Could not load local shield", ex);
        }
    }

    // ---------------------------------------------------------------- upload / delete

    public static void upload(byte[] png) {
        UUID self = selfUuid();
        if (self == null) { status = "Not logged in."; return; }
        if (!hasToken()) { status = "Saved locally. No upload token in this build, so others can't see it."; return; }
        if (png.length > ShieldImageProcessor.MAX_UPLOAD_BYTES) { status = "Image over 2MB, not uploaded."; return; }
        status = "Uploading...";
        POOL.execute(() -> {
            try {
                String sha = existingSha(self);
                JsonObject body = new JsonObject();
                body.addProperty("message", "Set shield for " + self);
                body.addProperty("content", Base64.getEncoder().encodeToString(png));
                body.addProperty("branch", BRANCH);
                if (sha != null) body.addProperty("sha", sha);
                HttpResponse<String> r = HTTP.send(api(self).PUT(HttpRequest.BodyPublishers.ofString(body.toString())).build(),
                        HttpResponse.BodyHandlers.ofString());
                if (r.statusCode() / 100 == 2) {
                    status = "Uploaded! Other players with the mod will see it within ~5 minutes.";
                    ShieldConfig.get().pendingUpload = false;
                } else {
                    status = "Upload failed (HTTP " + r.statusCode() + ").";
                    ShieldConfig.get().pendingUpload = true;
                }
            } catch (Exception ex) {
                status = "Upload failed: " + ex.getClass().getSimpleName();
                ShieldConfig.get().pendingUpload = true;
            }
            ShieldConfig.save();
        });
    }

    public static void deleteRemote() {
        UUID self = selfUuid();
        if (self == null || !hasToken()) return;
        POOL.execute(() -> {
            try {
                String sha = existingSha(self);
                if (sha != null) {
                    JsonObject body = new JsonObject();
                    body.addProperty("message", "Remove shield for " + self);
                    body.addProperty("sha", sha);
                    body.addProperty("branch", BRANCH);
                    HttpResponse<String> r = HTTP.send(api(self).method("DELETE", HttpRequest.BodyPublishers.ofString(body.toString())).build(),
                            HttpResponse.BodyHandlers.ofString());
                    if (r.statusCode() / 100 != 2) throw new RuntimeException("HTTP " + r.statusCode());
                }
                ShieldConfig.get().pendingDelete = false;
                status = "Shield removed (also from the repository).";
            } catch (Exception ex) {
                ShieldConfig.get().pendingDelete = true;
                status = "Removed locally; repository delete failed, will retry next launch.";
            }
            ShieldConfig.save();
        });
    }

    /** Retry interrupted work on launch. */
    public static void retryPending(byte[] localPng) {
        ShieldConfig c = ShieldConfig.get();
        if (c.pendingDelete) deleteRemote();
        else if (c.pendingUpload && localPng != null) upload(localPng);
    }

    private static HttpRequest.Builder api(UUID u) {
        return HttpRequest.newBuilder(URI.create(API + u + ".png")).timeout(Duration.ofSeconds(30))
                .header("Authorization", "Bearer " + token()).header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28").header("User-Agent", "CustomShieldMod")
                .header("Content-Type", "application/json");
    }

    private static String existingSha(UUID u) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create(API + u + ".png?ref=" + BRANCH)).timeout(Duration.ofSeconds(30))
                .header("Authorization", "Bearer " + token()).header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28").header("User-Agent", "CustomShieldMod").GET().build();
        HttpResponse<String> r = HTTP.send(req, HttpResponse.BodyHandlers.ofString());
        if (r.statusCode() == 404) return null;
        if (r.statusCode() / 100 != 2) throw new RuntimeException("HTTP " + r.statusCode());
        return JsonParser.parseString(r.body()).getAsJsonObject().get("sha").getAsString();
    }
}
