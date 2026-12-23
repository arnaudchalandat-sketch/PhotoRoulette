package org.francestudent.photoroulette;

import java.nio.charset.StandardCharsets;

/** QR code, version 5 with medium correction: 37 modules, 84 bytes at most. Enough for an invitation. */
final class Qr {
    static final int SIZE = 37;
    private static final int BLOCKS = 2;
    private static final int DATA = 43;
    private static final int CORRECTION = 24;

    private final boolean[][] dark = new boolean[SIZE][SIZE];
    private final boolean[][] fixed = new boolean[SIZE][SIZE];

    private Qr() {
    }

    /** Modules by row, then column. */
    static boolean[][] encode(String text) {
        byte[] codewords = interleave(content(text.getBytes(StandardCharsets.UTF_8)));
        Qr best = null;
        int lowest = Integer.MAX_VALUE;
        for (int mask = 0; mask < 8; mask++) {
            Qr candidate = new Qr();
            candidate.patterns();
            candidate.format(mask);
            candidate.fill(codewords, mask);
            int penalty = candidate.penalty();
            if (penalty < lowest) {
                lowest = penalty;
                best = candidate;
            }
        }
        return best.dark;
    }

    private static byte[] content(byte[] text) {
        byte[] data = new byte[BLOCKS * DATA];
        if (text.length > data.length - 2) throw new IllegalArgumentException("too long");
        // Mode 0100, length on 8 bits, bytes, then a terminator: everything is shifted by 4 bits.
        data[0] = (byte) (0x40 | text.length >> 4);
        data[1] = (byte) (text.length << 4);
        for (int i = 0; i < text.length; i++) {
            data[i + 1] |= (byte) ((text[i] & 0xFF) >> 4);
            data[i + 2] = (byte) (text[i] << 4);
        }
        for (int i = text.length + 2, pad = 0xEC; i < data.length; i++, pad ^= 0xEC ^ 0x11) data[i] = (byte) pad;
        return data;
    }

    private static byte[] interleave(byte[] data) {
        byte[] result = new byte[BLOCKS * (DATA + CORRECTION)];
        byte[] divisor = divisor();
        for (int block = 0; block < BLOCKS; block++) {
            byte[] remainder = new byte[CORRECTION];
            for (int i = 0; i < DATA; i++) {
                byte value = data[block * DATA + i];
                result[i * BLOCKS + block] = value;
                int factor = (value ^ remainder[0]) & 0xFF;
                System.arraycopy(remainder, 1, remainder, 0, CORRECTION - 1);
                remainder[CORRECTION - 1] = 0;
                for (int j = 0; j < CORRECTION; j++) remainder[j] ^= (byte) multiply(divisor[j] & 0xFF, factor);
            }
            for (int i = 0; i < CORRECTION; i++) result[(DATA + i) * BLOCKS + block] = remainder[i];
        }
        return result;
    }

    private static byte[] divisor() {
        byte[] result = new byte[CORRECTION];
        result[CORRECTION - 1] = 1;
        int root = 1;
        for (int i = 0; i < CORRECTION; i++) {
            for (int j = 0; j < CORRECTION; j++) {
                result[j] = (byte) multiply(result[j] & 0xFF, root);
                if (j + 1 < CORRECTION) result[j] ^= result[j + 1];
            }
            root = multiply(root, 2);
        }
        return result;
    }

    private static int multiply(int a, int b) {
        int result = 0;
        for (int i = 7; i >= 0; i--) {
            result = result << 1 ^ (result >>> 7) * 0x11D;
            result ^= (b >>> i & 1) * a;
        }
        return result;
    }

    private void set(int row, int column, boolean value) {
        if (row < 0 || column < 0 || row >= SIZE || column >= SIZE) return;
        dark[row][column] = value;
        fixed[row][column] = true;
    }

    private void patterns() {
        for (int i = 0; i < SIZE; i++) {
            set(6, i, i % 2 == 0);
            set(i, 6, i % 2 == 0);
        }
        for (int[] center : new int[][]{{3, 3}, {3, SIZE - 4}, {SIZE - 4, 3}}) {
            for (int y = -4; y <= 4; y++) {
                for (int x = -4; x <= 4; x++) {
                    int distance = Math.max(Math.abs(x), Math.abs(y));
                    set(center[0] + y, center[1] + x, distance != 2 && distance != 4);
                }
            }
        }
        for (int y = -2; y <= 2; y++) {
            for (int x = -2; x <= 2; x++) set(30 + y, 30 + x, Math.max(Math.abs(x), Math.abs(y)) != 1);
        }
    }

    private void format(int mask) {
        // Medium correction is 00.
        int remainder = mask;
        for (int i = 0; i < 10; i++) remainder = remainder << 1 ^ (remainder >>> 9) * 0x537;
        int bits = (mask << 10 | remainder) ^ 0x5412;
        for (int i = 0; i < 15; i++) {
            boolean value = (bits >>> i & 1) != 0;
            if (i < 6) set(i, 8, value);
            else if (i < 8) set(i + 1, 8, value);
            else if (i == 8) set(8, 7, value);
            else set(8, 14 - i, value);
            if (i < 8) set(8, SIZE - 1 - i, value);
            else set(SIZE - 15 + i, 8, value);
        }
        set(SIZE - 8, 8, true);
    }

    private void fill(byte[] codewords, int mask) {
        int bit = 0;
        for (int right = SIZE - 1; right >= 1; right -= 2) {
            if (right == 6) right = 5;
            for (int step = 0; step < SIZE; step++) {
                int row = (right + 1 & 2) == 0 ? SIZE - 1 - step : step;
                for (int column = right; column > right - 2; column--) {
                    if (fixed[row][column]) continue;
                    boolean value = bit < codewords.length * 8 && (codewords[bit >>> 3] >>> (7 - (bit & 7)) & 1) != 0;
                    bit++;
                    dark[row][column] = value ^ masked(mask, row, column);
                }
            }
        }
    }

    private static boolean masked(int mask, int y, int x) {
        switch (mask) {
            case 0: return (x + y) % 2 == 0;
            case 1: return y % 2 == 0;
            case 2: return x % 3 == 0;
            case 3: return (x + y) % 3 == 0;
            case 4: return (x / 3 + y / 2) % 2 == 0;
            case 5: return x * y % 2 + x * y % 3 == 0;
            case 6: return (x * y % 2 + x * y % 3) % 2 == 0;
            default: return ((x + y) % 2 + x * y % 3) % 2 == 0;
        }
    }

    /** Long runs, blocks and imbalance make a code harder to read. */
    private int penalty() {
        int result = 0;
        int count = 0;
        for (int a = 0; a < SIZE; a++) {
            int rowRun = 0;
            int columnRun = 0;
            for (int b = 0; b < SIZE; b++) {
                rowRun = b > 0 && dark[a][b] == dark[a][b - 1] ? rowRun + 1 : 1;
                columnRun = b > 0 && dark[b][a] == dark[b - 1][a] ? columnRun + 1 : 1;
                for (int run : new int[]{rowRun, columnRun}) result += run == 5 ? 3 : run > 5 ? 1 : 0;
                if (dark[a][b]) count++;
                if (a > 0 && b > 0 && dark[a][b] == dark[a - 1][b] && dark[a][b] == dark[a][b - 1]
                        && dark[a][b] == dark[a - 1][b - 1]) result += 3;
            }
        }
        return result + Math.abs(count * 20 - SIZE * SIZE * 10) / (SIZE * SIZE) * 10;
    }
}
