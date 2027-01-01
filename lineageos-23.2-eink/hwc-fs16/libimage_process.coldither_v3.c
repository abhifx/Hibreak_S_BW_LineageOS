// Proper full-frame serpentine Floyd-Steinberg to 16 levels for the HiBreak S
// e-ink composer buffer (1440x720 landscape RGBA, i.e. 720x1440 portrait).
//
// The composer splits its EffectHandler across 8 strip tasks along the
// landscape width. Only the first strip task (left == 0) runs and it dithers
// the whole rectangle; the others return immediately. The worker walks the
// image in portrait row-major order (portrait row = landscape column),
// alternating scan direction per row, with one 16-row tile gathered into a
// small stack buffer so every memory access is a contiguous 64-byte line of
// 16 RGBA pixels instead of a stride-5760 walk.
//
// 16 physical panel levels: 0,17,...,255 (top nibble = panel level 0..15).
// Luma uses the composer's own convertToGray weights (38R+75G+15B)>>7, so a
// neutral SF frame passes through unchanged and the final 8-bit gray value is
// exactly the quantised level. Pure black and pure white source pixels are
// locked to 0 / 255 and absorb incident error so UI paper and text stay clean.
// Integer FS uses 1/16-pixel weighted error with round-to-nearest (no
// threshold jitter and no per-strip error reset).

typedef unsigned char u8;
typedef unsigned int u32;
typedef unsigned long long u64;

#define TILE 16
#define MAXH 768

__attribute__((visibility("default")))
int xrz_colorDither(void *src, void *dst, void *prevSrc, void *prevDst,
                    u64 r0, u64 r1, int stride) {
    int left = (int)(u32)r0;
    int top = (int)(u32)(r0 >> 32);
    int right = (int)(u32)r1;
    int bottom = (int)(u32)(r1 >> 32);

    if (left != 0 || top != 0) return 0; /* other 7 strip tasks do nothing */
    if (stride <= 0 || (stride & 3)) return 0;
    int W = stride >> 2; /* RGBA row stride -> full 1440-column landscape width */
    int H = bottom - top; /* strips only split width; this is the full 720 rows */
    if (W <= 0 || H <= 0 || H > MAXH) return 0;
    (void)right;

    int cur[MAXH + 2];
    int nxt[MAXH + 2];
    u8 tile[TILE][MAXH];
    int i;

    for (i = 0; i < H + 2; i++) { cur[i] = 0; nxt[i] = 0; }

    int x = 0;
    while (x < W) {
        int nk = W - x;
        if (nk > TILE) nk = TILE;

        /* Gather 16 portrait rows: one 64-byte cache line per landscape row. */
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
            for (i = 0; i < H + 2; i++) nxt[i] = 0;

            int inRow = 0;
            int y = (dir == 1) ? 0 : (H - 1);
            for (int n = 0; n < H; n++, y += dir) {
                int s = tile[k][y];
                int v = s + ((cur[y + 1] + inRow + 8) >> 4);
                if (v < 0) v = 0;
                else if (v > 255) v = 255;
                int lvl = (v + 8) / 17;
                int q = lvl * 17;
                int e = v - q;
                /* Endpoint guard: near-end source values stay solid and absorb error,
                 * so diffusion cannot seed isolated speckles at ramp ends.
                 * Source-based so accumulated error cannot punch through dark/bright regions. */
                if (s <= 12) {
                    q = 0;
                    e = 0;
                } else if (s >= 243) {
                    q = 255;
                    e = 0;
                } else {
                    if (dir == 1) {
                        nxt[y]     += 3 * e;
                        nxt[y + 1] += 5 * e;
                        nxt[y + 2] += 1 * e;
                    } else {
                        nxt[y + 2] += 3 * e;
                        nxt[y + 1] += 5 * e;
                        nxt[y]     += 1 * e;
                    }
                }
                /* inRow is always the right-neighbor FS term (7/16). */
                inRow = 7 * e;
                tile[k][y] = (u8)q;
            }
            for (i = 0; i < H + 2; i++) {
                int t = cur[i];
                cur[i] = nxt[i];
                nxt[i] = t;
            }
        }

        /* Scatter 16 processed portrait rows back as 16 RGBA pixels per line. */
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
