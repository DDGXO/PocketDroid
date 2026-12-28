package pocketdroid;

import java.io.ByteArrayOutputStream;

/**
 * A baseline H.264 encoder for the screen. An IDR picture is I_16x16
 * macroblocks with CAVLC residual: prediction (vertical, horizontal, DC or
 * plane, whichever is closest), the integer transform, and a quantiser
 * chosen so the picture fits about half the bits of the interval it stands
 * for. The reconstruction the decoder will have is kept exactly, sample for
 * sample, so nothing drifts.
 *
 * Between IDRs a picture is a P picture in which a macroblock that has not
 * changed much since the picture the decoder has is skipped (a few bits for
 * the whole screen when nothing moves) and a changed one is I_PCM, exact
 * again. When a bit rate was asked for, a P picture spends about that much
 * per frame: changed macroblocks beyond the budget keep the old samples for
 * one more picture and are taken next time (the starting point moves, so no
 * part of the screen waits for ever).
 */
final class AvcEnc {
    private AvcEnc() { }

    private static final class Bits {
        final ByteArrayOutputStream o = new ByteArrayOutputStream();
        int cur, n;
        void bit(int b) { cur = cur << 1 | b & 1; if (++n == 8) { o.write(cur); cur = 0; n = 0; } }
        void bits(int v, int k) { for (int i = k - 1; i >= 0; i--) bit(v >> i); }
        void ue(int v) { int x = v + 1, k = 31 - Integer.numberOfLeadingZeros(x); bits(0, k); bits(x, k + 1); }
        void se(int v) { ue(v <= 0 ? -2 * v : 2 * v - 1); }
        void align() { while (n != 0) bit(0); }
        void raw(byte[] b, int off, int len) { align(); o.write(b, off, len); }
        byte[] rbsp() { bit(1); align(); return o.toByteArray(); }
    }

    /** Annex B: start code, header, and no 00 00 00 or 00 00 01 inside. */
    private static void nal(ByteArrayOutputStream o, int header, byte[] rbsp) {
        o.write(0); o.write(0); o.write(0); o.write(1); o.write(header);
        int zeros = 0;
        for (byte b : rbsp) {
            if (zeros >= 2 && (b & 0xff) <= 3) { o.write(3); zeros = 0; }
            o.write(b);
            zeros = b == 0 ? zeros + 1 : 0;
        }
    }

    static byte[] sps(int w, int h) {
        int cw = (w + 15) / 16, ch = (h + 15) / 16;
        Bits b = new Bits();
        b.bits(66, 8); b.bits(0, 8); b.bits(42, 8); // baseline, level 4.2
        b.ue(0); // sps id
        b.ue(0); // log2_max_frame_num_minus4
        b.ue(0); b.ue(0); // pic_order_cnt_type, log2_max_pic_order_cnt_lsb_minus4
        b.ue(1); // max_num_ref_frames: the picture before
        b.bit(0); // gaps
        b.ue(cw - 1); b.ue(ch - 1);
        b.bit(1); // frame_mbs_only
        b.bit(1); // direct_8x8_inference
        if (cw * 16 != w || ch * 16 != h) { b.bit(1); b.ue(0); b.ue((cw * 16 - w) / 2); b.ue(0); b.ue((ch * 16 - h) / 2); }
        else b.bit(0);
        b.bit(1); // vui: nothing is reordered, two pictures are kept
        b.bit(0); b.bit(0); b.bit(0); b.bit(0); b.bit(0); b.bit(0); b.bit(0); b.bit(0);
        b.bit(1); b.bit(1); b.ue(0); b.ue(0); b.ue(0); b.ue(0); b.ue(0); b.ue(2);
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        nal(o, 0x67, b.rbsp());
        return o.toByteArray();
    }

    static byte[] pps() {
        Bits b = new Bits();
        b.ue(0); b.ue(0); // pps id, sps id
        b.bit(0); // CAVLC
        b.bit(0); // bottom_field_pic_order_in_frame_present
        b.ue(0); // num_slice_groups_minus1
        b.ue(0); b.ue(0); // ref idx defaults
        b.bit(0); b.bits(0, 2); // weighted pred / bipred
        b.se(0); b.se(0); b.se(0); // qp (26), qs, chroma qp offset
        b.bit(1); // deblocking filter control present
        b.bit(0); // constrained intra pred
        b.bit(0); // redundant pic cnt
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        nal(o, 0x68, b.rbsp());
        return o.toByteArray();
    }

    static byte[] config(int w, int h) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        byte[] s = sps(w, h), p = pps();
        o.write(s, 0, s.length); o.write(p, 0, p.length);
        return o.toByteArray();
    }

    // ---- CAVLC tables (H.264 clause 9.2), the same words the decoder reads ----
    private static final String[] TOKEN_WORDS = {
        "1 000101 01 00000111 000100 001 000000111 00000110 0000101 00011 0000000111 000000110 00000101 000011 00000000111 0000000110 000000101 0000100 0000000001111 00000000110 0000000101 00000100 0000000001011 0000000001110 00000000101 000000100 0000000001000 0000000001010 0000000001101 0000000100 00000000001111 00000000001110 0000000001001 00000000100 00000000001011 00000000001010 00000000001101 0000000001100 000000000001111 000000000001110 00000000001001 00000000001100 000000000001011 000000000001010 000000000001101 00000000001000 0000000000001111 000000000000001 000000000001001 000000000001100 0000000000001011 0000000000001110 0000000000001101 000000000001000 0000000000000111 0000000000001010 0000000000001001 0000000000001100 0000000000000100 0000000000000110 0000000000000101 0000000000001000",
        "11 001011 10 000111 00111 011 0000111 001010 001001 0101 00000111 000110 000101 0100 00000100 0000110 0000101 00110 000000111 00000110 00000101 001000 00000001111 000000110 000000101 000100 00000001011 00000001110 00000001101 0000100 000000001111 00000001010 00000001001 000000100 000000001011 000000001110 000000001101 00000001100 000000001000 000000001010 000000001001 00000001000 0000000001111 0000000001110 0000000001101 000000001100 0000000001011 0000000001010 0000000001001 0000000001100 0000000000111 00000000001011 0000000000110 0000000001000 00000000001001 00000000001000 00000000001010 0000000000001 00000000000111 00000000000110 00000000000101 00000000000100",
        "1111 001111 1110 001011 01111 1101 001000 01100 01110 1100 0001111 01010 01011 1011 0001011 01000 01001 1010 0001001 001110 001101 1001 0001000 001010 001001 1000 00001111 0001110 0001101 01101 00001011 00001110 0001010 001100 000001111 00001010 00001101 0001100 000001011 000001110 00001001 00001100 000001000 000001010 000001101 00001000 0000001101 000000111 000001001 000001100 0000001001 0000001100 0000001011 0000001010 0000000101 0000001000 0000000111 0000000110 0000000001 0000000100 0000000011 0000000010",
        "01 000111 1 000100 000110 001 000011 0000011 0000010 000101 000010 00000011 00000010 0000000",
    };
    private static final String[] ZERO_WORDS = {
        "1 011 010 0011 0010 00011 00010 000011 000010 0000011 0000010 00000011 00000010 000000011 000000010 000000001",
        "111 110 101 100 011 0101 0100 0011 0010 00011 00010 000011 000010 000001 000000",
        "0101 111 110 101 0100 0011 100 011 0010 00011 00010 000001 00001 000000",
        "00011 111 0101 0100 110 101 100 0011 011 0010 00010 00001 00000",
        "0101 0100 0011 111 110 101 100 011 0010 00001 0001 00000",
        "000001 00001 111 110 101 100 011 010 0001 001 000000",
        "000001 00001 101 100 011 11 010 0001 001 000000",
        "000001 0001 00001 011 11 10 010 001 000000",
        "000001 000000 0001 11 10 001 01 00001",
        "00001 00000 001 11 10 01 0001",
        "0000 0001 001 010 1 011",
        "0000 0001 01 1 001",
        "000 001 1 01",
        "00 01 1",
        "0 1",
        "1 01 001 000",
        "1 01 00",
        "1 0",
    };
    private static final String[] RUN_WORDS = {
        "1 0", "1 01 00", "11 10 01 00", "11 10 01 001 000", "11 10 011 010 001 000", "11 000 001 011 010 101 100",
        "111 110 101 100 011 010 001 0001 00001 000001 0000001 00000001 000000001 0000000001 00000000001",
    };
    /** token[class][total][ones] packed code << 5 | length; class 3 is chroma DC. */
    private static final int[][][] TOKEN = new int[4][17][4];
    private static final int[][] ZEROS = new int[18][16];
    private static final int[][] RUNS = new int[7][15];
    static {
        for (int c = 0; c < 4; c++) {
            String[] w = TOKEN_WORDS[c].split(" ");
            int at = 0, max = c == 3 ? 4 : 16;
            for (int total = 0; total <= max; total++)
                for (int ones = 0; ones <= Math.min(3, total); ones++)
                    TOKEN[c][total][ones] = pack(w[at++]);
        }
        for (int i = 0; i < 18; i++) {
            String[] w = ZERO_WORDS[i].split(" ");
            for (int j = 0; j < w.length; j++) ZEROS[i][j] = pack(w[j]);
        }
        for (int i = 0; i < 7; i++) {
            String[] w = RUN_WORDS[i].split(" ");
            for (int j = 0; j < w.length; j++) RUNS[i][j] = pack(w[j]);
        }
    }
    private static int pack(String w) { return Integer.parseInt(w, 2) << 5 | w.length(); }
    private static void word(Bits b, int packed) { b.bits(packed >> 5, packed & 31); }

    /** One residual block in scan order: class 0-2 by the neighbours, 3 chroma DC, 4 many neighbours. */
    private static void cavlc(Bits b, int[] scan, int n, int cls) {
        int total = 0, last = -1;
        for (int i = 0; i < n; i++) if (scan[i] != 0) { total++; last = i; }
        int ones = 0;
        for (int i = last; i >= 0 && ones < 3; i--) {
            if (scan[i] == 0) continue;
            if (Math.abs(scan[i]) != 1) break;
            ones++;
        }
        if (cls == 4) b.bits(total == 0 ? 3 : (total - 1) * 4 + ones, 6);
        else word(b, TOKEN[cls][total][ones]);
        if (total == 0) return;
        int[] pos = new int[total], lev = new int[total];
        int k = 0;
        for (int i = 0; i < n; i++) if (scan[i] != 0) { pos[k] = i; lev[k] = scan[i]; k++; }
        // levels from the end of the scan backwards; the ones at the end are a sign each
        for (int i = 0; i < ones; i++) b.bit(lev[total - 1 - i] < 0 ? 1 : 0);
        int sl = total > 10 && ones < 3 ? 1 : 0;
        for (int i = ones; i < total; i++) {
            int v = lev[total - 1 - i];
            int c = v > 0 ? 2 * v - 2 : -2 * v - 1;
            if (i == ones && ones < 3) c -= 2;
            if (sl == 0) {
                if (c < 14) { b.bits(0, c); b.bit(1); }
                else if (c < 30) { b.bits(0, 14); b.bit(1); b.bits(c - 14, 4); }
                else {
                    int z = 15, base = 30;
                    while (c >= base + (1 << (z - 3))) { base += 1 << (z - 3); z++; }
                    b.bits(0, z); b.bit(1); b.bits(c - base, z - 3);
                }
            } else if (c < 15 << sl) {
                b.bits(0, c >> sl); b.bit(1); b.bits(c & ((1 << sl) - 1), sl);
            } else {
                int z = 15, base = 15 << sl;
                while (c >= base + (1 << (z - 3))) { base += 1 << (z - 3); z++; }
                b.bits(0, z); b.bit(1); b.bits(c - base, z - 3);
            }
            if (sl == 0) sl = 1;
            if (Math.abs(v) > 3 << (sl - 1) && sl < 6) sl++;
        }
        int zeros = last + 1 - total;
        if (total < n) word(b, ZEROS[total - 1 + (n == 4 ? 15 : 0)][zeros]);
        int left = zeros;
        for (int i = 0; i + 1 < total && left > 0; i++) {
            int run = pos[total - 1 - i] - pos[total - 2 - i] - 1;
            word(b, RUNS[Math.min(left, 7) - 1][run]);
            left -= run;
        }
    }

    private static int cls(int a, int b) { // 64: no neighbour there
        int n = a == 64 && b == 64 ? 0 : a == 64 ? b : b == 64 ? a : (a + b + 1) >> 1;
        return n < 2 ? 0 : n < 4 ? 1 : n < 8 ? 2 : 4;
    }

    // quantiser tables by qp % 6 and coefficient position class (even/even, odd/odd, other)
    private static final int[][] MF = { { 13107, 5243, 8066 }, { 11916, 4660, 7490 }, { 10082, 4194, 6554 },
        { 9362, 3647, 5825 }, { 8192, 3355, 5103 }, { 7282, 2893, 4559 } };
    private static final int[][] VS = { { 10, 16, 13 }, { 11, 18, 14 }, { 13, 20, 16 },
        { 14, 23, 18 }, { 16, 25, 20 }, { 18, 29, 23 } };
    private static final int[] QPC = { 0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20,
        21, 22, 23, 24, 25, 26, 27, 28, 29, 29, 30, 31, 32, 32, 33, 34, 34, 35, 35, 36, 36, 37, 37, 37, 38, 38, 38, 39, 39, 39, 39 };
    private static final int[] ZZ = { 0, 1, 4, 8, 5, 2, 3, 6, 9, 12, 13, 10, 7, 11, 14, 15 };
    private static final int[] BX = { 0, 1, 0, 1, 2, 3, 2, 3, 0, 1, 0, 1, 2, 3, 2, 3 };
    private static final int[] BY = { 0, 0, 1, 1, 0, 0, 1, 1, 2, 2, 3, 3, 2, 2, 3, 3 };

    private static int clip(int v) { return v < 0 ? 0 : v > 255 ? 255 : v; }
    private static int posClass(int y, int x) { return (y & 1) == 0 && (x & 1) == 0 ? 0 : (y & 1) != 0 && (x & 1) != 0 ? 1 : 2; }

    /** Forward transform of a 4x4 residual; returns coefficients in raster order. */
    private static int[] fwd(int[] x) {
        int[] t = new int[16], y = new int[16];
        for (int i = 0; i < 4; i++) {
            int a = x[i * 4], b = x[i * 4 + 1], c = x[i * 4 + 2], d = x[i * 4 + 3];
            t[i * 4] = a + b + c + d; t[i * 4 + 1] = 2 * a + b - c - 2 * d;
            t[i * 4 + 2] = a - b - c + d; t[i * 4 + 3] = a - 2 * b + 2 * c - d;
        }
        for (int i = 0; i < 4; i++) {
            int a = t[i], b = t[i + 4], c = t[i + 8], d = t[i + 12];
            y[i] = a + b + c + d; y[i + 4] = 2 * a + b - c - 2 * d;
            y[i + 8] = a - b - c + d; y[i + 12] = a - 2 * b + 2 * c - d;
        }
        return y;
    }

    /** What the decoder adds for dequantised coefficients c, onto prediction p (4x4, raster). */
    private static void add4(int[] p, int[] c) {
        int[] t = new int[16], z = new int[16];
        for (int i = 0; i < 4; i++) {
            int a = c[i * 4] + c[i * 4 + 2], b = c[i * 4] - c[i * 4 + 2];
            int e = (c[i * 4 + 1] >> 1) - c[i * 4 + 3], f = c[i * 4 + 1] + (c[i * 4 + 3] >> 1);
            t[i * 4] = a + f; t[i * 4 + 1] = b + e; t[i * 4 + 2] = b - e; t[i * 4 + 3] = a - f;
        }
        for (int i = 0; i < 4; i++) {
            int a = t[i] + t[i + 8], b = t[i] - t[i + 8];
            int e = (t[i + 4] >> 1) - t[i + 12], f = t[i + 4] + (t[i + 12] >> 1);
            z[i] = a + f; z[i + 4] = b + e; z[i + 8] = b - e; z[i + 12] = a - f;
        }
        for (int i = 0; i < 16; i++) p[i] = clip(p[i] + ((z[i] + 32) >> 6));
    }

    /** One encoding session: it remembers the picture the decoder has. */
    static final class Enc {
        private final int w, h, cw, ch, fps;
        private int bitrate, keyEvery;
        private byte[] py, pu, pv; // what the decoder has, whole macroblocks
        private int frameNum, poc, idrId, sinceKey, startAt;
        boolean key; // the picture just made is an IDR
        boolean wantKey = true;
        int lastQp; // quantiser of the last IDR, for whoever asks

        Enc(int w, int h, int bitrate, int fps, int keySeconds) {
            this.w = w; this.h = h; this.cw = (w + 15) / 16; this.ch = (h + 15) / 16;
            this.bitrate = bitrate; this.fps = Math.max(1, fps);
            this.keyEvery = keySeconds > 0 ? keySeconds * this.fps : 0;
        }
        void bitrate(int rate) { if (rate > 0) bitrate = rate; }

        /** The planes made whole macroblocks, the edge repeated. */
        private byte[][] whole(byte[] y, int ys, byte[] u, int us, byte[] v, int vs) {
            byte[] wy = new byte[cw * 16 * ch * 16], wu = new byte[cw * 8 * ch * 8], wv = new byte[cw * 8 * ch * 8];
            for (int j = 0; j < ch * 16; j++) {
                int sy = Math.min(j, h - 1);
                for (int i = 0; i < cw * 16; i++) wy[j * cw * 16 + i] = y[sy * ys + Math.min(i, w - 1)];
            }
            for (int j = 0; j < ch * 8; j++) {
                int sy = Math.min(j, h / 2 - 1);
                for (int i = 0; i < cw * 8; i++) {
                    wu[j * cw * 8 + i] = u[sy * us + Math.min(i, w / 2 - 1)];
                    wv[j * cw * 8 + i] = v[sy * vs + Math.min(i, w / 2 - 1)];
                }
            }
            return new byte[][] { wy, wu, wv };
        }

        /** Changed enough to be worth exact samples again; quantiser error alone is not. */
        private boolean changed(byte[][] p, int mx, int my) {
            for (int j = 0; j < 16; j++) {
                int at = (my * 16 + j) * cw * 16 + mx * 16;
                for (int i = 0; i < 16; i++) if (Math.abs((p[0][at + i] & 255) - (py[at + i] & 255)) > 16) return true;
            }
            for (int c = 0; c < 2; c++) {
                byte[] was = c == 0 ? pu : pv;
                for (int j = 0; j < 8; j++) {
                    int at = (my * 8 + j) * cw * 8 + mx * 8;
                    for (int i = 0; i < 8; i++) if (Math.abs((p[c + 1][at + i] & 255) - (was[at + i] & 255)) > 16) return true;
                }
            }
            return false;
        }

        private void pcm(Bits b, byte[][] p, int mx, int my, int type) {
            b.ue(type);
            byte[] mb = new byte[384];
            int at = 0;
            for (int j = 0; j < 16; j++) { System.arraycopy(p[0], (my * 16 + j) * cw * 16 + mx * 16, mb, at, 16); at += 16; }
            for (int c = 0; c < 2; c++)
                for (int j = 0; j < 8; j++) { System.arraycopy(p[c + 1], (my * 8 + j) * cw * 8 + mx * 8, mb, at, 8); at += 8; }
            b.raw(mb, 0, mb.length);
            // the decoder has these samples now
            for (int j = 0; j < 16; j++) System.arraycopy(p[0], (my * 16 + j) * cw * 16 + mx * 16, py, (my * 16 + j) * cw * 16 + mx * 16, 16);
            for (int c = 0; c < 2; c++) {
                byte[] was = c == 0 ? pu : pv;
                for (int j = 0; j < 8; j++) System.arraycopy(p[c + 1], (my * 8 + j) * cw * 8 + mx * 8, was, (my * 8 + j) * cw * 8 + mx * 8, 8);
            }
        }

        // ---- IDR: I_16x16 with CAVLC, reconstructed as the decoder does ----

        /** Prediction of a 16x16 (luma) or 8x8 (chroma) block from the reconstruction. */
        private int[] predict(byte[] rec, int stride, int x0, int y0, int n, int mode, boolean chroma) {
            int[] p = new int[n * n];
            boolean left = x0 > 0, top = y0 > 0;
            if (!chroma) {
                if (mode == 0) { // vertical
                    for (int y = 0; y < n; y++) for (int x = 0; x < n; x++) p[y * n + x] = rec[(y0 - 1) * stride + x0 + x] & 255;
                } else if (mode == 1) { // horizontal
                    for (int y = 0; y < n; y++) { int v = rec[(y0 + y) * stride + x0 - 1] & 255; for (int x = 0; x < n; x++) p[y * n + x] = v; }
                } else if (mode == 2) { // DC
                    int a = 0, b = 0;
                    if (left) for (int y = 0; y < n; y++) a += rec[(y0 + y) * stride + x0 - 1] & 255;
                    if (top) for (int x = 0; x < n; x++) b += rec[(y0 - 1) * stride + x0 + x] & 255;
                    int v = left && top ? (a + b + 16) >> 5 : !left && !top ? 128 : (a + b + 8) >> 4;
                    java.util.Arrays.fill(p, v);
                } else plane(rec, stride, x0, y0, n, p);
            } else {
                if (mode == 0) { // DC, a value for each quarter
                    for (int by = 0; by < 2; by++) for (int bx = 0; bx < 2; bx++) {
                        int a = 0, b = 0;
                        for (int y = 0; y < 4; y++) if (left) a += rec[(y0 + by * 4 + y) * stride + x0 - 1] & 255;
                        for (int x = 0; x < 4; x++) if (top) b += rec[(y0 - 1) * stride + x0 + bx * 4 + x] & 255;
                        int v;
                        if (bx == by) v = left && top ? (a + b + 4) >> 3 : left ? (a + 2) >> 2 : top ? (b + 2) >> 2 : 128;
                        else if (bx > by) v = top ? (b + 2) >> 2 : left ? (a + 2) >> 2 : 128;
                        else v = left ? (a + 2) >> 2 : top ? (b + 2) >> 2 : 128;
                        for (int y = 0; y < 4; y++) for (int x = 0; x < 4; x++) p[(by * 4 + y) * n + bx * 4 + x] = v;
                    }
                } else if (mode == 1) { // horizontal
                    for (int y = 0; y < n; y++) { int v = rec[(y0 + y) * stride + x0 - 1] & 255; for (int x = 0; x < n; x++) p[y * n + x] = v; }
                } else if (mode == 2) { // vertical
                    for (int y = 0; y < n; y++) for (int x = 0; x < n; x++) p[y * n + x] = rec[(y0 - 1) * stride + x0 + x] & 255;
                } else plane(rec, stride, x0, y0, n, p);
            }
            return p;
        }

        private void plane(byte[] rec, int stride, int x0, int y0, int n, int[] p) {
            int half = n / 2, a = 0, b = 0;
            for (int k = 0; k < half; k++) {
                a += (k + 1) * ((rec[(y0 - 1) * stride + x0 + half + k] & 255) - (rec[(y0 - 1) * stride + x0 + half - 2 - k] & 255));
                b += (k + 1) * ((rec[(y0 + half + k) * stride + x0 - 1] & 255) - (rec[(y0 + half - 2 - k) * stride + x0 - 1] & 255));
            }
            int bb = n == 16 ? (5 * a + 32) >> 6 : (34 * a + 32) >> 6;
            int cc = n == 16 ? (5 * b + 32) >> 6 : (34 * b + 32) >> 6;
            int aa = 16 * ((rec[(y0 - 1) * stride + x0 + n - 1] & 255) + (rec[(y0 + n - 1) * stride + x0 - 1] & 255));
            int m = half - 1;
            for (int y = 0; y < n; y++) for (int x = 0; x < n; x++)
                p[y * n + x] = clip((aa + bb * (x - m) + cc * (y - m) + 16) >> 5);
        }

        private int sad(byte[] src, int stride, int x0, int y0, int n, int[] p) {
            int s = 0;
            for (int y = 0; y < n; y++) for (int x = 0; x < n; x++)
                s += Math.abs((src[(y0 + y) * stride + x0 + x] & 255) - p[y * n + x]);
            return s;
        }

        /** Quantise one 4x4 (DC left to its Hadamard block); fills scan-order levels and dequantised raster. */
        private int quantBlock(int[] resid, int qp, int[] scan, int[] deq) {
            int[] y = fwd(resid);
            int q6 = qp / 6, qr = qp % 6, f = (1 << (15 + q6)) / 3, nz = 0;
            for (int i = 1; i < 16; i++) {
                int yy = y[ZZ[i]];
                int z = (Math.abs(yy) * MF[qr][posClass(ZZ[i] / 4, ZZ[i] % 4)] + f) >> (15 + q6);
                if (yy < 0) z = -z;
                scan[i - 1] = z;
                if (z != 0) nz++;
                deq[ZZ[i]] = ((z * 16 * VS[qr][posClass(ZZ[i] / 4, ZZ[i] % 4)]) << q6) + 8 >> 4;
            }
            return nz;
        }

        /** An IDR at one quantiser: bytes, and the reconstruction in py/pu/pv. */
        private byte[] idr(byte[][] src, int qp) {
            byte[] ry = new byte[py.length], ru = new byte[pu.length], rv = new byte[pv.length];
            byte[][] rec = { ry, ru, rv };
            int[] nzY = new int[cw * 4 * ch * 4];
            int[][] nzC = { new int[cw * 2 * ch * 2], new int[cw * 2 * ch * 2] };
            int qc = QPC[Math.max(0, Math.min(51, qp))];
            Bits b = new Bits();
            b.ue(0); b.ue(7); b.ue(0); // first_mb, slice_type I (all), pps
            b.bits(0, 4); // frame_num
            b.ue(idrId & 0xffff); // idr_pic_id, counted by the caller when kept
            b.bits(0, 4); // pic_order_cnt_lsb
            b.bit(1); b.bit(0); // no_output_of_prior_pics, long_term_reference
            b.se(qp - 26); b.ue(1); // slice_qp_delta, disable_deblocking_filter_idc
            for (int my = 0; my < ch; my++) for (int mx = 0; mx < cw; mx++) {
                // luma mode: closest prediction among those the neighbours allow
                int mode = 2, best = Integer.MAX_VALUE;
                int[] pred = null;
                for (int m = 0; m < 4; m++) {
                    if (m == 0 && my == 0 || m == 1 && mx == 0 || m == 3 && (mx == 0 || my == 0)) continue;
                    int[] p = predict(ry, cw * 16, mx * 16, my * 16, 16, m, false);
                    int s = sad(src[0], cw * 16, mx * 16, my * 16, 16, p);
                    if (s < best) { best = s; mode = m; pred = p; }
                }
                // chroma mode, both planes together
                int cmode = 0; best = Integer.MAX_VALUE;
                int[][] cpred = null;
                for (int m = 0; m < 4; m++) {
                    if (m == 1 && mx == 0 || m == 2 && my == 0 || m == 3 && (mx == 0 || my == 0)) continue;
                    int[][] p = { predict(ru, cw * 8, mx * 8, my * 8, 8, m, true), predict(rv, cw * 8, mx * 8, my * 8, 8, m, true) };
                    int s = sad(src[1], cw * 8, mx * 8, my * 8, 8, p[0]) + sad(src[2], cw * 8, mx * 8, my * 8, 8, p[1]);
                    if (s < best) { best = s; cmode = m; cpred = p; }
                }
                // luma residual blocks
                int[][] scanY = new int[16][15], deqY = new int[16][16];
                int[] dcY = new int[16];
                boolean lumaAc = false;
                for (int k = 0; k < 16; k++) {
                    int[] resid = new int[16];
                    for (int y = 0; y < 4; y++) for (int x = 0; x < 4; x++) {
                        int sx = mx * 16 + BX[k] * 4 + x, sy = my * 16 + BY[k] * 4 + y;
                        resid[y * 4 + x] = (src[0][sy * cw * 16 + sx] & 255) - pred[(BY[k] * 4 + y) * 16 + BX[k] * 4 + x];
                    }
                    dcY[k] = 0;
                    for (int v : resid) dcY[k] += v;
                    if (quantBlock(resid, qp, scanY[k], deqY[k]) > 0) lumaAc = true;
                }
                // luma DC: Hadamard over the block sums, quantised as the decoder scales it back
                int[] dcScan = new int[16], dcDeq = new int[16];
                {
                    int[] m = new int[16];
                    for (int k = 0; k < 16; k++) m[BY[k] * 4 + BX[k]] = dcY[k];
                    int[] hd = hadamard4(m);
                    int div = VS[qp % 6][0] << (qp / 6);
                    int[] z = new int[16];
                    for (int i = 0; i < 16; i++) {
                        int v = (Math.abs(hd[i]) + div / 3) / div;
                        z[i] = hd[i] < 0 ? -v : v;
                    }
                    for (int i = 0; i < 16; i++) dcScan[i] = z[ZZ[i]];
                    int[] back = hadamard4(z);
                    int l = 16 * VS[qp % 6][0], q6 = qp / 6;
                    for (int k = 0; k < 16; k++) {
                        int v = back[BY[k] * 4 + BX[k]] * l;
                        dcDeq[k] = q6 >= 6 ? v << (q6 - 6) : (v + (1 << (5 - q6))) >> (6 - q6);
                    }
                }
                // chroma residual
                int[][][] scanC = new int[2][4][15], deqC = new int[2][4][16];
                int[][] dcScanC = new int[2][4], dcDeqC = new int[2][4];
                boolean chromaDc = false, chromaAc = false;
                for (int c = 0; c < 2; c++) {
                    int[] dc = new int[4];
                    for (int k = 0; k < 4; k++) {
                        int[] resid = new int[16];
                        for (int y = 0; y < 4; y++) for (int x = 0; x < 4; x++) {
                            int sx = mx * 8 + (k & 1) * 4 + x, sy = my * 8 + (k >> 1) * 4 + y;
                            resid[y * 4 + x] = (src[c + 1][sy * cw * 8 + sx] & 255) - cpred[c][((k >> 1) * 4 + y) * 8 + (k & 1) * 4 + x];
                        }
                        dc[k] = 0;
                        for (int v : resid) dc[k] += v;
                        if (quantBlock(resid, qc, scanC[c][k], deqC[c][k]) > 0) chromaAc = true;
                    }
                    int[] hd = { dc[0] + dc[1] + dc[2] + dc[3], dc[0] - dc[1] + dc[2] - dc[3],
                        dc[0] + dc[1] - dc[2] - dc[3], dc[0] - dc[1] - dc[2] + dc[3] };
                    int div = VS[qc % 6][0] << (qc / 6);
                    int[] z = new int[4];
                    for (int i = 0; i < 4; i++) {
                        int v = (Math.abs(hd[i]) * 2 + div / 3) / div;
                        z[i] = hd[i] < 0 ? -v : v;
                        dcScanC[c][i] = z[i];
                        if (z[i] != 0) chromaDc = true;
                    }
                    int[] f = { z[0] + z[1] + z[2] + z[3], z[0] - z[1] + z[2] - z[3],
                        z[0] + z[1] - z[2] - z[3], z[0] - z[1] - z[2] + z[3] };
                    for (int k = 0; k < 4; k++)
                        dcDeqC[c][k] = ((f[k] * 16 * VS[qc % 6][0]) << (qc / 6)) >> 5;
                }
                int cbpChroma = chromaAc ? 2 : chromaDc ? 1 : 0;
                b.ue(1 + mode + 4 * cbpChroma + (lumaAc ? 12 : 0)); // I_16x16 mb_type
                b.ue(cmode); // intra_chroma_pred_mode
                b.se(0); // mb_qp_delta
                // luma DC block, neighbours: left block row 0, top block column 0
                cavlc(b, dcScan, 16, cls(mx > 0 ? nzY[(my * 4) * cw * 4 + mx * 4 - 1] : 64,
                    my > 0 ? nzY[(my * 4 - 1) * cw * 4 + mx * 4] : 64));
                if (lumaAc) for (int k = 0; k < 16; k++) {
                    int bx = BX[k], by = BY[k];
                    int a = bx > 0 ? nzY[(my * 4 + by) * cw * 4 + mx * 4 + bx - 1]
                        : mx > 0 ? nzY[(my * 4 + by) * cw * 4 + mx * 4 - 1] : 64;
                    int t = by > 0 ? nzY[(my * 4 + by - 1) * cw * 4 + mx * 4 + bx]
                        : my > 0 ? nzY[(my * 4 - 1) * cw * 4 + mx * 4 + bx] : 64;
                    cavlc(b, scanY[k], 15, cls(a, t));
                    int nz = 0;
                    for (int v : scanY[k]) if (v != 0) nz++;
                    nzY[(my * 4 + by) * cw * 4 + mx * 4 + bx] = nz;
                } else for (int k = 0; k < 16; k++) nzY[(my * 4 + BY[k]) * cw * 4 + mx * 4 + BX[k]] = 0;
                if (cbpChroma > 0) for (int c = 0; c < 2; c++) cavlc(b, dcScanC[c], 4, 3);
                for (int c = 0; c < 2; c++) for (int k = 0; k < 4; k++) {
                    int bx = k & 1, by = k >> 1, at = (my * 2 + by) * cw * 2 + mx * 2 + bx;
                    if (cbpChroma == 2) {
                        int a = bx > 0 ? nzC[c][at - 1] : mx > 0 ? nzC[c][(my * 2 + by) * cw * 2 + mx * 2 - 1] : 64;
                        int t = by > 0 ? nzC[c][at - cw * 2] : my > 0 ? nzC[c][(my * 2 - 1) * cw * 2 + mx * 2 + bx] : 64;
                        cavlc(b, scanC[c][k], 15, cls(a, t));
                        int nz = 0;
                        for (int v : scanC[c][k]) if (v != 0) nz++;
                        nzC[c][at] = nz;
                    } else nzC[c][at] = 0;
                }
                // reconstruction, exactly the decoder's samples
                for (int k = 0; k < 16; k++) {
                    int[] p = new int[16];
                    for (int y = 0; y < 4; y++) for (int x = 0; x < 4; x++)
                        p[y * 4 + x] = pred[(BY[k] * 4 + y) * 16 + BX[k] * 4 + x];
                    deqY[k][0] = dcDeq[k];
                    add4(p, deqY[k]);
                    for (int y = 0; y < 4; y++) for (int x = 0; x < 4; x++)
                        ry[(my * 16 + BY[k] * 4 + y) * cw * 16 + mx * 16 + BX[k] * 4 + x] = (byte) p[y * 4 + x];
                }
                for (int c = 0; c < 2; c++) for (int k = 0; k < 4; k++) {
                    int[] p = new int[16];
                    for (int y = 0; y < 4; y++) for (int x = 0; x < 4; x++)
                        p[y * 4 + x] = cpred[c][((k >> 1) * 4 + y) * 8 + (k & 1) * 4 + x];
                    deqC[c][k][0] = cbpChroma > 0 ? dcDeqC[c][k] : 0;
                    if (cbpChroma < 2) java.util.Arrays.fill(deqC[c][k], 1, 16, 0);
                    add4(p, deqC[c][k]);
                    for (int y = 0; y < 4; y++) for (int x = 0; x < 4; x++)
                        rec[c + 1][(my * 8 + (k >> 1) * 4 + y) * cw * 8 + mx * 8 + (k & 1) * 4 + x] = (byte) p[y * 4 + x];
                }
            }
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            nal(o, 0x65, b.rbsp());
            py = ry; pu = ru; pv = rv;
            return o.toByteArray();
        }

        private int[] hadamard4(int[] m) {
            int[] t = new int[16], o = new int[16];
            for (int i = 0; i < 4; i++) {
                int a = m[i * 4], b = m[i * 4 + 1], c = m[i * 4 + 2], d = m[i * 4 + 3];
                t[i * 4] = a + b + c + d; t[i * 4 + 1] = a + b - c - d;
                t[i * 4 + 2] = a - b - c + d; t[i * 4 + 3] = a - b + c - d;
            }
            for (int i = 0; i < 4; i++) {
                int a = t[i], b = t[i + 4], c = t[i + 8], d = t[i + 12];
                o[i] = a + b + c + d; o[i + 4] = a + b - c - d;
                o[i + 8] = a - b - c + d; o[i + 12] = a - b + c - d;
            }
            return o;
        }

        /** An IDR within about half the bits of its interval; the quantiser follows the size. */
        private byte[] idrBudgeted(byte[][] src) {
            if (bitrate <= 0) { lastQp = 20; return idr(src, 20); }
            double seconds = keyEvery > 0 ? (double) keyEvery / fps : 2.0;
            long target = Math.max(bitrate / 8L / fps * 4, (long) (bitrate / 8.0 * seconds * 0.5));
            int qp = 26;
            byte[] best = null;
            byte[][] bestRec = null;
            int bestQp = qp;
            for (int tries = 0; tries < 5; tries++) {
                byte[] out = idr(src, qp);
                if (out.length <= target && (best == null || best.length > target || out.length > best.length)
                        || best == null || best.length > target && out.length < best.length) {
                    best = out; bestRec = new byte[][] { py, pu, pv }; bestQp = qp;
                }
                if (out.length > target) {
                    if (qp >= 44) break;
                    qp = Math.min(44, qp + Math.max(1, (int) Math.round(6 * Math.log((double) out.length / target) / Math.log(2))));
                } else if (out.length < target * 0.55 && qp > 16) {
                    qp = Math.max(16, qp - Math.max(1, (int) Math.round(6 * Math.log((double) target / out.length) / Math.log(2)) - 1));
                } else break;
            }
            py = bestRec[0]; pu = bestRec[1]; pv = bestRec[2];
            lastQp = bestQp;
            return best;
        }

        byte[] frame(byte[] y, int ys, byte[] u, int us, byte[] v, int vs) {
            byte[][] p = whole(y, ys, u, us, v, vs);
            int total = cw * ch;
            boolean[] diff = new boolean[total];
            int changed = 0;
            if (py != null) for (int my = 0; my < ch; my++) for (int mx = 0; mx < cw; mx++)
                if (diff[my * cw + mx] = changed(p, mx, my)) changed++;
            key = py == null || wantKey || keyEvery > 0 && sinceKey >= keyEvery || changed > total * 17 / 20;
            if (key) {
                if (py == null) { py = new byte[cw * 16 * ch * 16]; pu = new byte[cw * 8 * ch * 8]; pv = new byte[cw * 8 * ch * 8]; }
                frameNum = 0; poc = 0; sinceKey = 0; wantKey = false;
                byte[] out = idrBudgeted(p);
                idrId++;
                return out;
            }
            Bits b = new Bits();
            sinceKey++;
            frameNum = frameNum + 1 & 15; poc = poc + 2 & 15;
            b.ue(0); b.ue(5); b.ue(0); // first_mb, slice_type P (all), pps
            b.bits(frameNum, 4);
            b.bits(poc, 4); // pic_order_cnt_lsb
            b.bit(0); // num_ref_idx_active_override_flag
            b.bit(0); // ref_pic_list_modification_flag_l0
            b.bit(0); // adaptive_ref_pic_marking_mode_flag: sliding window
            b.se(0); b.ue(1);
            // about the bit rate for this frame, at least a little of the screen
            int budget = bitrate > 0 ? Math.max(8192, bitrate / 8 / fps) : Integer.MAX_VALUE;
            int spent = 0, skip = 0;
            for (int k = 0; k < total; k++) {
                int at = (startAt + k) % total, mx = at % cw, my = at / cw;
                if (!diff[at] || spent > budget) { skip++; continue; }
                // macroblocks are written in raster order; a deferred one is simply
                // skipped here and taken in a later picture
                spent += 386;
                diff[at] = false;
            }
            // what was chosen (diff cleared), in the order the decoder reads it
            skip = 0;
            for (int my = 0; my < ch; my++) for (int mx = 0; mx < cw; mx++) {
                int at = my * cw + mx;
                boolean take = !diff[at] && changed(p, mx, my);
                if (!take) { skip++; continue; }
                b.ue(skip); skip = 0;
                pcm(b, p, mx, my, 30); // I_PCM in a P slice
            }
            if (skip > 0) b.ue(skip);
            startAt = total == 0 ? 0 : (startAt + Math.max(1, total / 8)) % total;
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            nal(o, 0x41, b.rbsp());
            return o.toByteArray();
        }
    }

    /** ARGB points (Sys.screen) to YUV420 planes of w x h, nearest neighbour. */
    static byte[][] fromArgb(int[] px, int sw, int sh, int w, int h) {
        byte[] y = new byte[w * h], u = new byte[w / 2 * (h / 2)], v = new byte[w / 2 * (h / 2)];
        for (int j = 0; j < h; j++) {
            int sy = Math.min(sh - 1, j * sh / h);
            for (int i = 0; i < w; i++) {
                int p = px[sy * sw + Math.min(sw - 1, i * sw / w)];
                int r = p >> 16 & 255, g = p >> 8 & 255, bl = p & 255;
                y[j * w + i] = (byte) clamp(((66 * r + 129 * g + 25 * bl + 128) >> 8) + 16);
                if ((i & 1) == 0 && (j & 1) == 0) {
                    int at = j / 2 * (w / 2) + i / 2;
                    u[at] = (byte) clamp(((-38 * r - 74 * g + 112 * bl + 128) >> 8) + 128);
                    v[at] = (byte) clamp(((112 * r - 94 * g - 18 * bl + 128) >> 8) + 128);
                }
            }
        }
        return new byte[][] { y, u, v };
    }

    private static int clamp(int x) { return x < 16 ? 16 : x > 240 ? 240 : x; }
}
