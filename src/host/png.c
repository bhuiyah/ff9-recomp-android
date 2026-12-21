// PNG images, 8-bit RGBA and RGB without interlacing (what mods ship: Moguri's world map has 65 of them,
// 29 megapixels), decoded into the texture's own buffer, rows bottom to top. The engine's Png.Read
// (Gfx/Device.cs) does every kind but byte by byte in managed code: 2 s of the first world map's
// loading on the Thor (GitHub #120). Anything else, or damaged data, returns 0 and is left to it.
#include <stdint.h>
#include <string.h>
#include <stdlib.h>
#include <zlib.h>
#if defined(__aarch64__)
#include <arm_neon.h>
#endif

static uint32_t be32(const uint8_t *p) { return (uint32_t)p[0] << 24 | (uint32_t)p[1] << 16 | (uint32_t)p[2] << 8 | p[3]; }

static inline int paeth(int a, int b, int c) {
    int p = a + b - c, pa = abs(p - a), pb = abs(p - b), pc = abs(p - c);
    return pa <= pb && pa <= pc ? a : pb <= pc ? b : c;
}

// undoes a row's filter in place; prev is the row above, already done (zeros for the first)
static void unfilter(int ft, uint8_t *cur, const uint8_t *prev, size_t n, int bpp) {
    size_t i = 0;
    switch (ft) {
    case 1:
        for (i = bpp; i < n; i++) cur[i] += cur[i - bpp];
        break;
    case 2:
#if defined(__aarch64__)
        for (; i + 16 <= n; i += 16) vst1q_u8(cur + i, vaddq_u8(vld1q_u8(cur + i), vld1q_u8(prev + i)));
#endif
        for (; i < n; i++) cur[i] += prev[i];
        break;
    case 3:
        for (; i < (size_t)bpp && i < n; i++) cur[i] += prev[i] >> 1;
        for (; i < n; i++) cur[i] += (cur[i - bpp] + prev[i]) >> 1;
        break;
    case 4:
#if defined(__aarch64__)
        if (bpp == 4) {     // one pixel at a time, its four channels together
            uint8x8_t a = vdup_n_u8(0), c = vdup_n_u8(0);
            for (; i + 4 <= n; i += 4) {
                uint32_t x, y;
                memcpy(&x, cur + i, 4); memcpy(&y, prev + i, 4);
                uint8x8_t b = vreinterpret_u8_u32(vdup_n_u32(y));
                uint16x8_t pa = vabdl_u8(b, c), pb = vabdl_u8(a, c);
                uint16x8_t pc = vreinterpretq_u16_s16(vabsq_s16(vreinterpretq_s16_u16(
                    vsubq_u16(vaddl_u8(a, b), vshll_n_u8(c, 1)))));
                uint8x8_t useA = vmovn_u16(vandq_u16(vcleq_u16(pa, pb), vcleq_u16(pa, pc)));
                uint8x8_t useB = vmovn_u16(vcleq_u16(pb, pc));
                a = vadd_u8(vreinterpret_u8_u32(vdup_n_u32(x)), vbsl_u8(useA, a, vbsl_u8(useB, b, c)));
                c = b;
                x = vget_lane_u32(vreinterpret_u32_u8(a), 0);
                memcpy(cur + i, &x, 4);
            }
            break;
        }
#endif
        for (; i < n; i++) {
            int a = i >= (size_t)bpp ? cur[i - bpp] : 0, c = i >= (size_t)bpp ? prev[i - bpp] : 0;
            cur[i] += paeth(a, prev[i], c);
        }
        break;
    }
}

// The size if this decoder does the image, else 0.
__attribute__((visibility("default"))) int ff9_png_info(const uint8_t *f, int len, int *w, int *h) {
    static const uint8_t sig[8] = { 0x89, 'P', 'N', 'G', 13, 10, 26, 10 };
    if (len < 33 || memcmp(f, sig, 8) || be32(f + 8) != 13 || memcmp(f + 12, "IHDR", 4)) return 0;
    uint32_t iw = be32(f + 16), ih = be32(f + 20);
    if (iw == 0 || ih == 0 || iw > 16384 || ih > 16384) return 0;
    if (f[24] != 8 || (f[25] != 6 && f[25] != 2) || f[26] || f[27] || f[28]) return 0;
    *w = (int)iw; *h = (int)ih;
    return 1;
}

// out: w * h * 4 bytes, as ff9_png_info gave them
__attribute__((visibility("default"))) int ff9_png_read(const uint8_t *f, int len, uint8_t *out, int w, int h) {
    int iw, ih;
    if (!ff9_png_info(f, len, &iw, &ih) || iw != w || ih != h) return 0;
    int bpp = f[25] == 6 ? 4 : 3;
    size_t stride = (size_t)w * bpp, row = (size_t)w * 4;
    uint8_t *lines = calloc(2, stride + 1);     // this row and the one above, each with its filter byte
    z_stream z;
    memset(&z, 0, sizeof z);
    if (!lines || inflateInit(&z) != Z_OK) { free(lines); return 0; }
    uint8_t *cur = lines, *prev = lines + stride + 1;
    z.next_out = cur; z.avail_out = (uInt)(stride + 1);
    int y = 0, ok = 1;
    size_t p = 33, end = (size_t)len;       // after IHDR and its checksum
    while (ok && y < h && p + 8 <= end) {
        size_t n = be32(f + p);
        if (n > end - p - 8) break;
        if (!memcmp(f + p + 4, "IEND", 4)) break;
        if (!memcmp(f + p + 4, "IDAT", 4)) {
            z.next_in = (Bytef *)(f + p + 8); z.avail_in = (uInt)n;
            while (y < h) {
                int r = inflate(&z, Z_NO_FLUSH);
                if (r != Z_OK && r != Z_STREAM_END && r != Z_BUF_ERROR) { ok = 0; break; }
                if (z.avail_out) {                          // the row goes on in the next chunk
                    if (r == Z_STREAM_END) ok = 0;
                    break;
                }
                if (cur[0] > 4) { ok = 0; break; }
                unfilter(cur[0], cur + 1, prev + 1, stride, bpp);
                uint8_t *o = out + (size_t)(h - 1 - y) * row;
                if (bpp == 4) memcpy(o, cur + 1, row);
                else for (int x = 0; x < w; x++) {
                    o[x * 4] = cur[1 + x * 3]; o[x * 4 + 1] = cur[2 + x * 3]; o[x * 4 + 2] = cur[3 + x * 3]; o[x * 4 + 3] = 255;
                }
                uint8_t *t = cur; cur = prev; prev = t;
                z.next_out = cur; z.avail_out = (uInt)(stride + 1);
                y++;
            }
        }
        p += 12 + n;
    }
    inflateEnd(&z);
    free(lines);
    return ok && y == h;
}
