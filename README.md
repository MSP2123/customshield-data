# Custom Shield (Fabric, Minecraft 1.21.11, client-only)

Set a custom image for the front of your shield. Players who have the mod see it; vanilla players and vanilla servers are unaffected. No server mod: GitHub is the backend (`shields/<uuid>.png` in this repo).

## How it works
- The image replaces only the 10x20 wood area at (2,2) of `shield_base_nopattern`; the rim, sides and handle stay vanilla. Output is a 1024x1024 opaque PNG (`RESOLUTION_SCALE = 16` in `ShieldImageProcessor`; auto-lowered if over 2MB).
- Rendering is per player: a mixin on `ShieldModelRenderer.render` swaps in a standalone mipmapped texture `customshield:shield/<uuid>` (not the block atlas). The owner is captured in `SpecialItemModel.update` (held-item context) and passed through `ItemRenderState.LayerRenderState`. Works first-person, third-person, other players, and the GUI (own shield). Banner-patterned shields stay vanilla.
- Other players' shields are fetched lazily, async, only for players actually rendered, from `raw.githubusercontent.com` (ETag re-check every 5 min, 404 = vanilla).

## Setup
1. Create a **public** repo `MSP2123/customshield-data` with a `main` branch (add any file, e.g. a README) and a `shields/` folder is created automatically on first upload.
2. Create a fine-grained token: GitHub > Settings > Developer settings > Fine-grained tokens. Repository access: *only* `customshield-data`. Permissions: **Contents: Read and write**.
3. Put it in `secrets.properties` (gitignored) next to `build.gradle`:
   ```
   github.token=github_pat_xxxxx
   ```
   or set env var `CUSTOMSHIELD_TOKEN`. See `secrets.properties.example`.
4. `./gradlew build` -> `build/libs/customshield-1.0.0.jar`. (Needs Gradle 9.2 via the wrapper, Java 21.)

The token is baked into the jar (`customshield-secrets.properties`); anyone extracting the jar can read it. Without a token the mod still works locally and can download others' shields, but cannot upload.

## Use
Mod Menu > Custom Shield > Configure, or the (unbound) keybind "Open Custom Shield settings". Drag & drop an image onto the screen (macOS also has a "Choose file" button using `osascript`), position the aspect-locked box (drag, scroll, or corner handle), press **Apply & Upload**. "Remove my shield" deletes the file from the repo. Config: `config/customshield/config.json`; your texture: `config/customshield/shield.png`.
