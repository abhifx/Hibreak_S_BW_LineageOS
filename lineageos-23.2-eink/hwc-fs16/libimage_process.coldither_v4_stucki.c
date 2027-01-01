// Full-frame serpentine Stucki error diffusion to 16 levels for the HiBreak S
// e-ink composer buffer (1440x720 landscape RGBA, i.e. 720x1440 portrait).
//
// Same call/slot contract as libimage_process.coldither_v3.c: only the first
// strip task (left == 0, top == 0) runs and dithers the whole frame; the
// other 7 strip tasks return immediately. The worker walks the image in
// portrait row-major order (portrait row = landscape column), alternating
// scan direction per row, gathering 16 portrait rows at a time so memory
// accesses are contiguous 64-byte RGBA cache lines.
//
// 16 physical panel levels: 0,17,...,255.
// Luma uses the composer's own convertToGray weights (38R+75G+15B)>>7.
// Pure black (0) and pure white (255) source pixels are locked to 0 / 255 and
// absorb error (e = 0). Stucki /42 weights:
//        X   8   4
//    2   4   8   4   2
//    1   2   4   2   1
// Error is kept as integer weighted sums; each pixel divides by 42 with
// round-to-nearest. No threshold jitter and no per-strip error reset.

typedef unsigned char u8;
typedef unsigned int u32;
typedef unsigned long long u64;

#define TILE 16
#define MAXH 768

static inline int div42(int a) {
    return a >= 0 ? (a + 21) / 42 : -((-a + 21) / 42);
}

__attribute__((visibility("default")))
int xrz_colorDither(void *src, void *dst, void *prevSrc, void *prevDst,
                     u64 r0, u64 r1, int stride) {
    int left = (int)(u32)r0;
    int top = (int)(u32)(r0 >> 32);
    int right = (int)(u32)r1;
    int bottom = (int)(r1 >> 32);

    if (left != 0 || top != 0) return 0;
    if (stride <= 0 || (stride & 3)) return 0;
    int W = stride >> 2;
    int H = bottom - top;
    if (W <= 0 || H <= 0 || H > MAXH) return 0;
    (void)right;

    int e1[MAXH + 4];
    int e2[MAXH + 4];
    int e3[MAXH + 4];
    u8 tile[TILE][MAXH];
    int i;
    for (i = 0; i < H + 2; i++) {
        e1[i] = 0;
        e2[i] = 0;
        e3[i] = 0;
    }

    int x = 0;
    while (x < W) {
        int nk = W - x;
        if (nk > TILE) nk = TILE;

        for (int y = 0; y < H; y++) {
            const u8 *sp = (const u8 *)src + (long)(top + y) * stride + (left + x) * 4;
            for (int k = 0; k < nk; k++) {
                const u8 *p = sp + k * 4;
                tile[k][y] = (u8)((38 * p[0] + 75 * p[1] + 15 * p[2]) >> 7);
            }
        }

        for (int k = 0; k < nk; k++) {
            int row = x + k;
            int dir = (row & 1) ? -1 : 1;
            int y = (dir == 1) ? 0 : (H - 1);
            for (int n = 0; n < H; n++, y += dir) {
                int s = tile[k][y];
                int v = s + div42(e1[y + 1]);
                if (v < 0) v = 0;
                else if (v > 255) v = 255;
                int lvl = (v + 8) / 17;
                int q = lvl * 17;
                int e = v - q;
                /* Endpoint guard: near-end source values stay solid and absorb error,
                 * so diffusion cannot seed isolated speckles (the "speckled ending").
                 * Thresholds are source-based (not v-based) so accumulated error cannot
                 * punch a bright dot through a dark region. 0-8/247-255 already round to
                 * the endpoint level; widening slightly gives cleaner Kindle-like ink/paper. */
                if (s <= 12) {
                    q = 0;
                    e = 0;
                } else if (s >= 243) {
                    q = 255;
                    e = 0;
                }
                if (e != 0) {
                    // same portrait row, ahead in the scan direction (8, 4)
                    int ty = y + dir;
                    if (ty >= 0 && ty < H) e1[ty + 1] += 8 * e;
                    ty = y + 2 * dir;
                    if (ty >= 0 && ty < H) e1[ty + 1] += 4 * e;
                    // next portrait row: 2 4 8 4 2
                    ty = y - 2;
                    if (ty >= 0 && ty < H) e2[ty + 1] += 2 * e;
                    ty = y - 1;
                    if (ty >= 0 && ty < H) e2[ty + 1] += 4 * e;
                    e2[y + 1] += 8 * e;
                    ty = y + 1;
                    if (ty < H) e2[ty + 1] += 4 * e;
                    ty = y + 2;
                    if (ty < H) e2[ty + 1] += 2 * e;
                    // row after next: 1 2 4 2 1
                    ty = y - 2;
                    if (ty >= 0 && ty < H) e3[ty + 1] += 1 * e;
                    ty = y - 1;
                    if (ty >= 0 && ty < H) e3[ty + 1] += 2 * e;
                    e3[y + 1] += 4 * e;
                    ty = y + 1;
                    if (ty < H) e3[ty + 1] += 2 * e;
                    ty = y + 2;
                    if (ty < H) e3[ty + 1] += 1 * e;
                }
                tile[k][y] = (u8)q;
            }
            for (i = 0; i < H + 2; i++) {
                int t = e1[i];
                e1[i] = e2[i];
                e2[i] = e3[i];
                e3[i] = t;
            }
            for (i = 0; i < H + 2; i++) e3[i] = 0;
        }

        for (int y = 0; y < H; y++) {
            u8 *dp = (u8 *)dst + (long)(top + y) * stride + (left + x) * 4;
            for (int k = 0; k < nk; k++) {
                u8 q = tile[k][y];
                u8 *d = dp + k * 4;
                d[0] = q;
                d[1] = q;
                d[2] = q;
                d[3] = 255;
            }
        }
        x += nk;
    }
    (void)prevSrc;
    (void)prevDst;
    return 0;
}
