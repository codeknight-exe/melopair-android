# MeloPair — Liquid Glass Obsidian Design System

**Stitch Project ID:** `6523389289894839599`  
**Stitch Design System:** `assets/3f22f7ad8c9a46c7aae18962fb14c8a8` (*Liquid Glass Obsidian*)  
**Platform:** Android (Kotlin + Jetpack Compose + Material 3 + AGSL `RuntimeShader`)

---

## 1. Aesthetic Direction & Mode Architecture

- **Full Aesthetic Mode (Default):**
  - **Desktop-Style Global Album Backdrop:** The currently playing track's album cover art is rendered at the root behind *every* screen (`Home`, `Search`, `Library`, `Rooms`, `Now Playing`), scaled `1.15x`, crossfaded over `700ms`, heavily blurred (`80px` GPU `RenderEffect` on API 31+, downsampled box-blur fallback on API < 31), and overlaid with a vertical `#0D0D0F` readability scrim (`0.52f` top → `0.68f` bottom).
  - **Optical Liquid Glass:** Floating chrome (`MiniPlayer`, `BottomNavigation` pill, `Search` bar, `Now Playing` control dock/cards) sits above the backdrop using a two-layer architecture:
    1. **Backdrop Refraction Layer (API 33+):** `GraphicsLayer` backdrop capture + AGSL `RuntimeShader` computing a rounded-rectangle Signed Distance Field (SDF), curved bezel normal (`bezelWidth = 16.dp`), `IOR = 1.48` lens refraction, and subtle `2.0px` RGB chromatic dispersion restricted to the curved bezel rim.
    2. **Crisp Foreground Layer:** Text, icons, and progress indicators are *never* blurred.
  - **Zero "AI Slop":** No neon purple/cyan gradients, no cluttered borders, no debug labels.
- **Lite Mode:**
  - Pure OLED `#000000` canvas, `#101013` solid surfaces, `1.dp` `#242429` borders, zero shaders, zero blur, zero heavy animations.

---

## 2. Color Tokens

| Token | Full Mode Value | Lite Mode Value | Usage |
| :--- | :--- | :--- | :--- |
| `canvas` | `#0D0D0F` (under `GlobalAlbumBackdrop`) | `#000000` | Root background |
| `surface` | `#131315` | `#101013` | Base opaque surface |
| `surfaceGlass` | `rgba(255, 255, 255, 0.07)` + `rgba(13, 13, 15, 0.22)` | `#101013` | Liquid Glass fill |
| `surfaceCard` | `rgba(255, 255, 255, 0.05)` | `#16161A` | List/card containers |
| `borderSpecular` | Linear gradient `White 42%` → `White 14%` → `White 8%` (`1.dp`) | `#242429` (`1.dp`) | Glass rim highlight |
| `crimson` (Primary Accent) | `#FA2D48` / `#E0284F` | `#FA2D48` | Active play, progress, primary CTA |
| `cyan` (Melo Rooms Accent) | `#38BDF8` | `#38BDF8` | Live room status & sync indicator |
| `textPrimary` | `#F5F5F7` | `#FFFFFF` | Titles, headings |
| `textSecondary` | `#A1A5B2` | `#9E9EA8` | Artist names, subtitles |
| `textMuted` | `#71717A` | `#71717A` | Timestamps, secondary metadata |

---

## 3. Typography & Spacing (8pt Grid)

- **Font Stack:** `Inter` / System Sans-Serif with multi-script line-height safety (`1.35x` for Devanagari/Gurmukhi matras).
- **Numeric:** `fontFeatureSettings = "tnum"` (`tabular-nums`) for all playback timestamps, room codes, and EQ/DSP readouts.
- **Scale:**
  - `display-hero`: `44sp` Bold, tracking `-0.03em`
  - `headline-lg-mobile`: `28sp` Bold, tracking `-0.02em`
  - `headline-md`: `22sp` SemiBold, tracking `-0.015em`
  - `headline-sm`: `17sp` SemiBold, tracking `-0.01em`
  - `body-lg`: `16sp` Regular
  - `body-md`: `14sp` Regular
  - `label-md`: `13sp` Medium
  - `caption`: `12sp` Regular
  - `label-caps`: `11sp` SemiBold, tracking `+0.08em`
- **Spacing Tokens:**
  - `space-xs`: `4.dp` | `space-sm`: `8.dp` | `space-md`: `16.dp` | `space-lg`: `24.dp` | `space-xl`: `32.dp` | `space-2xl`: `48.dp`
  - **Bottom Clearance:** `140.dp` when MiniPlayer is visible, `80.dp` otherwise.

---

## 4. Screen & Component Architecture

1. **Home Feed:**
   - Top bar: `MeloPair` wordmark, subtle Lite Mode pill toggle, User Avatar orb.
   - Mood filter pills (`All`, `Energize`, `Relax`, `Focus`, `Workout`) — crisp white selected pill, frosted glass unselected pills.
   - `Picked for You` horizontal square artwork cards (`16.dp` radius), `Trending Now` compact track rows, `New Releases`.
2. **Search & Live Suggestions:**
   - Top `LiquidGlassSurface` search bar pill (`24.dp` radius).
   - Filter chips (`All`, `Songs`, `Albums`, `Artists`, `Playlists`) + live autocomplete suggestion chips + clean result rows.
3. **Now Playing Sheet (`ModalBottomSheet`):**
   - Large rounded-2xl artwork with ambient glow, title/artist, Favorite + Download glass buttons.
   - Isolated seekbar with `tabular-nums` timestamps.
   - Primary playback dock (`Prev`, `Play/Pause`, `Next`) + segmented tabs (`Lyrics`, `Up Next`, `Audio Lab` for 3D/8D Spatial & 5-band EQ).
4. **Library & Melo Rooms:**
   - Melo Rooms: Live status pill (`#38BDF8` dot + 6-digit code + `HOSTING`/`SYNCED`), Host/Join glass cards.
   - Library: Segmented tabs (`Liked`, `History`, `Offline`, `Playlists`) with transparent tab bar over `GlobalAlbumBackdrop`.
5. **Floating Bottom Chrome:**
   - **MiniPlayer Pill (`24.dp` radius):** `2.dp` crimson progress track, `46.dp` rounded-10 artwork, title/artist, Prev/Play-Pause/Next controls, swipe-left/right track skip.
   - **Detached Navigation Pill (`32.dp` radius):** `[Home · Rooms · Library]` + detached circular `[Search]` glass orb.

---

## 5. Performance Optimization Rules

- **State Read Isolation:** Pass `() -> Long` / `() -> Float` lambdas to seekbars, progress bars, and lyric highlighters so 100ms progress ticks never recompose parent screens or `LiquidGlassSurface` shaders.
- **Lazy List Stability:** Provide `key` and `contentType` on all `LazyColumn` / `LazyRow` items; mark UI models `@Immutable` / `@Stable`.
- **Shader Scoping:** Apply AGSL `LiquidGlassSurface` ONLY to persistent floating chrome (`MiniPlayer`, `BottomNav`, `SearchBar`, `NowPlaying` dock/cards) — never inside repeating list rows.
- **Coil Image Sizing:** Specify explicit `size(...)` on `ImageRequest` thumbnails to avoid decoding full-res bitmaps inside scrolling rows.
