# LIMG v1.0 Specification

(См. в чате: зафиксированный черновик спецификации v1.0)
- Расширение: .limg, MIME: image/x-limg
- Big-Endian, Header 28 bytes, Layer record 16 bytes (fixed)
- Data block: zlib (RFC 1950), CRC32 IEEE по распакованным данным
- Примитивы: 0 ellipse, 1 rect, 2 triangle, 3 soft radial spot
- Blend: 0 normal, 1 multiply, 2 screen
- Водяной знак 6px: flag bit0, сетка 3x2, фиксированная палитра, только финальный кадр
