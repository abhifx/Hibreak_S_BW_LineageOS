typedef unsigned char u8;
typedef unsigned int u32;
typedef unsigned long long u64;
typedef long long i64;

#define MAXH 768

static inline int clampi(int v, int lo, int hi) {
    return v < lo ? lo : (v > hi ? hi : v);
}

__attribute__((visibility("default")))
int xrz_colorDither(void *src, void *dst, void *prevSrc, void *prevDst,
                    u64 r0, u64 r1, int stride) {
    int left = (int)(u32)r0;
    int top = (int)(u32)(r0 >> 32);
    int right = (int)(u32)r1;
    int bottom = (int)(u32)(r1 >> 32);
    int height = bottom - top;
    if (height <= 0 || height > MAXH || right <= left) return 0;
    int lut[256];
    for (int i = 0; i < 256; i++) lut[i] = ((i * 240 + 2160) >> 12) * 17;
    int errA[3][MAXH + 2];
    int errB[3][MAXH + 2];
    for (int c = 0; c < 3; c++)
        for (int i = 0; i < height + 2; i++) { errA[c][i] = 0; errB[c][i] = 0; }
    u8 *s = (u8 *)src;
    u8 *d = (u8 *)dst;
    for (int x = left; x < right; x++) {
        int dir = ((x - left) & 1) ? -1 : 1;
        int y = (dir == 1) ? top : (bottom - 1);
        for (int n = 0; n < height; n++, y += dir) {
            int idx = y - top + 1;
            u8 *sp = s + (i64)y * stride + x * 4;
            u32 px = (u32)sp[0] | ((u32)sp[1] << 8) | ((u32)sp[2] << 16) | ((u32)sp[3] << 24);
            u32 out = px & 0xff000000u;
            // hash-based small horizontal-decorrelating threshold jitter (windowed at 0/255)
            u32 h = (u32)(x * 374761393u) + (u32)(y * 668265263u) + 0x9e3779b9u;
            h = (h ^ (h >> 13)) * 1274126177u;
            h ^= h >> 16;
            int jit = ((int)(short)(h >> 16) * 2) >> 16;   // +/-2 code levels
            int es[3];
            for (int c = 0; c < 3; c++) {
                int srcb = (int)((px >> (8 * c)) & 0xffu);
                int q;
                int v = srcb + (errA[c][idx] >> 4);
                if (srcb == 0) {
                    if (v < 0) v = 0; else if (v > 255) v = 255;
                    q = 0;
                } else if (srcb == 255) {
                    if (v < 0) v = 0; else if (v > 255) v = 255;
                    q = 255;
                } else {
                    if (v < 0) v = 0; else if (v > 255) v = 255;
                    int w = 8;
                    if (srcb < 8) w = srcb;
                    else if (srcb > 247) w = 255 - srcb;
                    int vv = clampi(v + ((jit * w) >> 3), 0, 255);
                    q = lut[vv];
                }
                es[c] = v - q;
                out |= (u32)q << (8 * c);
            }
            u8 *dp = d + (i64)y * stride + x * 4;
            dp[0] = (u8)out; dp[1] = (u8)(out >> 8); dp[2] = (u8)(out >> 16); dp[3] = (u8)(out >> 24);
            for (int c = 0; c < 3; c++) {
                int e = es[c];
                int yn = idx + dir;
                if (yn >= 1 && yn <= height) errA[c][yn] += 7 * e;
                if (x + 1 < right) {
                    int yd = idx - dir;
                    int yp = idx + dir;
                    if (yd >= 1 && yd <= height) errB[c][yd] += 3 * e;
                    errB[c][idx] += 5 * e;
                    if (yp >= 1 && yp <= height) errB[c][yp] += 1 * e;
                }
            }
        }
        for (int c = 0; c < 3; c++) {
            for (int i = 0; i < height + 2; i++) {
                errA[c][i] = errB[c][i];
                errB[c][i] = 0;
            }
        }
    }
    (void)prevSrc; (void)prevDst;
    return 0;
}
