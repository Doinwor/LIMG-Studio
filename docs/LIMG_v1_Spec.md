# LIMG v1.0 Specification (Prototype Draft)

## 1. Overview
`.limg` is a binary format for artistic image reconstruction. It stores a sequence of semi-transparent drawing layers (not pixels). Renderer reconstructs the image by drawing layers over a background.

- Extension: `.limg`
- MIME: `image/x-limg`
- Byte order: Big-Endian (all multi-byte fields)
- Compression: zlib (RFC 1950, Java Deflater default / browser DecompressionStream('deflate'))
- Checksum: IEEE CRC32 over **uncompressed** layer data block

## 2. File structure
| Area | Size | Compression | Description |
|---|---:|---|---|
| Header | 28 bytes | none | metadata + sizes + CRC |
| Layer Data Block | `compressedSize` bytes | zlib | `layerCount * 16` bytes uncompressed |

`uncompressedSize` MUST equal `layerCount * 16`.

## 3. Header (28 bytes, Big-Endian)
| Offset | Size | Type | Name | Description |
|---:|---:|---|---|---|
| 0x00 | 4 | bytes | magic | `LIMG` (`4C 49 4D 47`) |
| 0x04 | 1 | uint8 | version | `0x01` for v1.0 |
| 0x05 | 1 | uint8 | flags | bit0 = watermark 6px, bits1..7 reserved (0) |
| 0x06 | 2 | uint16 | refWidth | reference/original width (px) |
| 0x08 | 2 | uint16 | refHeight | reference/original height (px) |
| 0x0A | 4 | uint8[4] | bgRGBA | background color, non-premultiplied RGBA |
| 0x0E | 2 | uint16 | layerCount | number of layers (0..65535) |
| 0x10 | 4 | uint32 | uncompressedSize | bytes of uncompressed layer data |
| 0x14 | 4 | uint32 | compressedSize | bytes of zlib-compressed layer data |
| 0x18 | 4 | uint32 | crc32 | IEEE CRC32 of uncompressed layer data |

### Flags
- bit0 (`0x01`) = `WATERMARK_6PX` enabled
- bits1..7 reserved = 0 in v1.0

### Validity
- magic == `LIMG`
- supported version
- `uncompressedSize == layerCount * 16`
- compressed block length == `compressedSize`
- CRC32(uncompressed layer data) == `crc32`
- `layerCount == 0` is valid (background + optional watermark)

## 4. Layer record (16 bytes, fixed)
| Offset | Size | Type | Name | Description |
|---:|---:|---|---|---|
| 0 | 1 | uint8 | typeBlend | low nibble shapeType, high nibble blendMode |
| 1 | 2 | uint16 | x | center X (0..65535) |
| 3 | 2 | uint16 | y | center Y (0..65535) |
| 5 | 2 | uint16 | rx | radius/half-width X (0..65535) |
| 7 | 2 | uint16 | ry | radius/half-height Y (0..65535) |
| 9 | 1 | uint8 | angle | rotation 0..255 -> 0..360° |
| 10 | 2 | uint16 | param | type-specific parameter (Big-Endian: hi, lo) |
| 12 | 4 | uint8[4] | color | RGBA, non-premultiplied |

### typeBlend
- `shapeType = typeBlend & 0x0F`
- `blendMode = (typeBlend >> 4) & 0x0F`

Shape types (v1.0): `0=ellipse`, `1=rect`, `2=triangle`, `3=soft radial spot`
Blend modes (v1.0): `0=normal(source-over)`, `1=multiply`, `2=screen`

## 5. Coordinate / angle mapping
- `px  = (x  / 65535.0) * targetWidth`
- `py  = (y  / 65535.0) * targetHeight`
- `prx = (rx / 65535.0) * targetWidth`
- `pry = (ry / 65535.0) * targetHeight`
- `angleRad = angle * 2π / 256`
- Coordinate system: origin top-left, +X right, +Y down
- Rotation: 0° points to +X, clockwise rotation (screen space)

## 6. Primitive geometry
### Type 0 - Ellipse
Center `(px,py)`, radii `(prx,pry)`, rotation `angleRad`, solid RGBA fill.

### Type 1 - Rotated rectangle
Center `(px,py)`, half-sizes `(prx,pry)` (local rect `[-prx..+prx, -pry..+pry]`), rotation `angleRad`.

### Type 2 - Triangle (exact)
`paramHi = p1 (int8)`, `paramLo = p2 (int8)`.
- `a1 = angleRad`
- `a2 = angleRad + 120°`
- `a3 = angleRad + 240°`
- `a2 += (p1 / 128.0) * 110°`
- `a3 += (p2 / 128.0) * 110°`
- `V1 = (px + prx*cos(a1), py + pry*sin(a1))`
- `V2 = (px + prx*cos(a2), py + pry*sin(a2))`
- `V3 = (px + prx*cos(a3), py + pry*sin(a3))`

### Type 3 - Soft radial spot
Same geometry as ellipse + radial gradient.
- `paramHi = hardness (uint8 0..255)`, `paramLo = 0x00`
- `hardness = paramHi / 255.0` (0 = very soft, 255 = almost hard edge)
- Gradient stops:
  - 0.0: RGBA `(R,G,B,A)`
  - `stopPos = hardness * 0.9`: RGBA `(R,G,B,A)`
  - 1.0: RGBA `(R,G,B,0)`

## 7. Rendering rules
1. Create target canvas (`targetWidth x targetHeight`).
2. Clear and fill background `bgRGBA` (`A=0` means transparent).
3. Draw layers in order index 0..N-1 (0 is bottom).
4. If watermark flag is set and rendering final frame (`currentLayer == layerCount`), draw watermark.
5. Antialiasing ON for layers/preview/export/web. Watermark may be pixel-snapped with AA off.

Clipping: shapes may extend outside canvas; clip to viewport.
Blend modes: W3C/CSS/Canvas2D semantics (non-premultiplied RGBA).

## 8. Watermark "6 pixels"
- Enabled by header flag bit0.
- Draw only on final full frame (not during intermediate X-ray steps).
- Grid 3x2 (left-to-right, top-to-bottom), no gaps, no rounding.
- Pixel size = `round(0.012 * min(targetW,targetH))` (min 2px recommended)
- Margin = `round(0.02 * min(targetW,targetH))`
- Bottom-right anchored.
- Fixed palette (ARGB):
  1. `#FF00E5FF`
  2. `#FF2979FF`
  3. `#FF651FFF`
  4. `#FF00E676`
  5. `#FFFFEA00`
  6. `#FFFF1744`

## 9. Encoder (v1.0 reference behavior)
- Input: JPG/PNG/BMP/WebP (EXIF orientation considered by loader where supported)
- Work buffer: downscaled copy (long side ~160..224px for speed)
- Start background: median color of source
- Greedy stochastic hill climbing:
  - generate N candidates, keep best, mutate M times
  - ~70% candidates spawned in high-error regions
  - color sampled from source at candidate position
- Presets (N+M): Fast 50+15, Standard 100+25 (prototype may use 80+20), Max 200+40
- Shape schedule: early layers large (up to 50-80%), later layers smaller (down to ~1-5%)
- Similarity shown in UI as percentage (derived from MSE ratio on work image)
- Seed is UI-only (not stored in .limg)
- Pause/continue and stop-and-save supported

## 10. Export / UX notes
- PNG export renders from layers at selected resolution; preserves transparency when bg alpha == 0.
- Compare-before/after available only in active conversion session (source not stored in .limg).
- Web player target: single JS file, reads .limg, inflates zlib, renders to canvas.
