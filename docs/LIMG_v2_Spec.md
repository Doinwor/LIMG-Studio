# LIMG v2.0 Specification (Locked Prototype)

## 0. Goal
LIMG v2.0 replaces v1 abstract-shape reconstruction with **color-layer stencil** rendering:
- Per-image adaptive palette (quantized colors)
- Ordered color layers (large/background -> small/details)
- Vector polygon contours per layer (Even-Odd fill) for sharp scalable output
- Small file size (target ~15-35 KB), deterministic conversion
- Keep J2ME-style Studio UI, reveal animation, X-ray by layers, 6px watermark

## 1. Container / Compatibility
- Same container extension: `.limg` (MIME `image/x-limg`)
- Magic: `LIMG`
- Version: `0x02` (v2.0). v1.0 = `0x01`
- Reader MUST support both v1 and v2 (dispatch by version byte)
- Byte order: Big-Endian
- Compression: one zlib (RFC 1950) block for payload
- CRC32: IEEE CRC32 over uncompressed payload

## 2. Header (28 bytes)
| Off | Size | Type | Name | Description |
|---:|---:|---|---|---|
| 0x00 | 4 | bytes | magic | `LIMG` |
| 0x04 | 1 | uint8 | version | `0x02` |
| 0x05 | 1 | uint8 | flags | bit0=watermark6px, bit1=hasAlpha(transparent bg) |
| 0x06 | 2 | uint16 | refWidth | reference width px |
| 0x08 | 2 | uint16 | refHeight | reference height px |
| 0x0A | 3 | uint8[3] | bgRGB | base background color (layer 0 color / fallback) |
| 0x0D | 1 | uint8 | colorCount | 1..64 actual palette entries |
| 0x0E | 2 | uint16 | layerCount | number of layers |
| 0x10 | 4 | uint32 | uncompressedSize | payload bytes after inflate |
| 0x14 | 4 | uint32 | compressedSize | zlib bytes |
| 0x18 | 4 | uint32 | crc32 | CRC32 of uncompressed payload |

Notes:
- If bit1(hasAlpha)=1, final background is transparent (bgRGB kept as fallback).
- If bit1=0, layer 0/background is opaque fill using bgRGB.

## 3. Compressed payload layout (uncompressed)
Payload is compressed as one zlib block:
1. Palette: `colorCount * 3` bytes (`RGB` per entry)
2. Layer records: `layerCount` records back-to-back

## 4. Palette
- `colorCount` entries, each 3 bytes: `R,G,B`
- Index 0 is base/background color (also duplicated in header bgRGB for convenience)
- Adaptive per image (K-Means++ in perceptual/Lab-like space, fixed seed deterministic)

## 5. Layer record
### 5.1 Layer header (14 bytes)
| Off | Size | Type | Name | Description |
|---:|---:|---|---|---|
| 0 | 1 | uint8 | colorIndex | palette index |
| 1 | 1 | uint8 | alpha | layer opacity 0..255 (usually 255) |
| 2 | 1 | uint8 | feather | edge softness 0..255 (0 = sharp) |
| 3 | 1 | uint8 | reserved | 0x00 |
| 4 | 2 | uint16 | minX | bbox min X (0..65535) |
| 6 | 2 | uint16 | minY | bbox min Y |
| 8 | 2 | uint16 | maxX | bbox max X |
| 10 | 2 | uint16 | maxY | bbox max Y |
| 12 | 2 | uint16 | contourCount | number of contours |

### 5.2 Contour encoding
For each contour:
| Field | Type | Description |
|---|---|---|
| pointCount | uint16 | number of points (>=3, or 0 special) |
| x0 | uint16 | first point X (absolute normalized) |
| y0 | uint16 | first point Y (absolute normalized) |
| dx,dy pairs | int16,int16 | `(pointCount-1)` deltas from previous point |

Coordinate normalization: uint16 range 0..65535 maps to canvas width/height.
Reconstruction: `p0=(x0,y0)`, `p[i]=p[i-1]+(dx,dy)`.

Special cases:
- `contourCount == 0` => full-canvas fill layer (uses colorIndex+alpha; bbox may cover full canvas). Used for layer 0 background.
- Contours are implicitly closed.
- Holes/islands represented by multiple contours in same layer with **Even-Odd** fill rule.

## 6. Rendering rules
1. Create target canvas.
2. Clear. If hasAlpha=0 fill with bgRGB (opaque); if hasAlpha=1 keep transparent.
3. Draw layers in file order (index 0 first).
4. For each layer:
   - skip if alpha==0
   - build path from contours
   - fill with palette[colorIndex] + alpha
   - fill rule Even-Odd
   - AA ON
   - feather>0: apply soft edge (prototype: blur layer mask/shape by feather-scaled radius)
5. Draw 6px watermark on final frame only (same v1 rules/palette/placement).

## 7. Watermark (same as v1)
- flag bit0
- 3x2 fixed palette, bottom-right, pixelSize=round(0.012*minSide), margin=round(0.02*minSide)
- only final frame, opaque, pixel-snapped

## 8. Conversion pipeline (v2)
1. Load source image (respect orientation where possible), optional transparency handling.
2. Preprocess: downscale to working resolution (512 standard / 768 high) + light denoise.
3. Quantize to N colors (16/24/32 preset, max 64) using K-Means++ with skin-tone/center weighting; deterministic seed.
4. Build per-color masks/regions from quantized image.
5. Extract contours per layer (Marching Squares), clean tiny islands/holes (<4..9 px threshold by preset).
6. Simplify contours (Ramer-Douglas-Peucker tolerance by preset).
7. Order layers by area descending (background first, details last). Layer 0 is full background fill.
8. Encode payload, zlib-compress, write header+payload.

Detail presets (prototype):
- Low/Poster: 16 colors, stronger simplification, higher noise cleanup
- Medium/Balance: 24 colors
- High/Photo: 32 colors, lighter simplification

## 9. UX (Studio)
- Presets: colors 16/24/32, detail Low/Med/High, edge smoothing Off/Soft, watermark on/off
- Telemetry: `Color i/N`, `Layer i/N`, `Similarity %`, `Weight KB`
- X-ray by color layers with color swatch + HEX
- Reveal animation: layer-by-layer "print" (step delay ~30-50ms)
- Export PNG sharp (AA contours; feather only if present)

## 10. Prototype decisions (explicit)
- Contour points stored as abs first point + int16 deltas (good zlib packing).
- Feather implemented as per-layer softness approximation in renderer (blurred edge pass) for prototype.
- Same-color may appear in multiple layers if needed (future optimization); prototype may emit one main layer per color plus background.
- Unknown v2 fields/reserved must be zero; reader tolerates reserved=0.
