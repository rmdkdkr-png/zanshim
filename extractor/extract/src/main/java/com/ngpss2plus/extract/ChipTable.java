/* SPDX-License-Identifier: GPL-2.0-or-later */
package com.ngpss2plus.extract;

final class ChipTable {
    // Alternating CRC32 and uncompressed size of each required stage or sound chip.
    static final int[][] REQUIRED = {
        {0xdfe51bf0, 1048576, 0x46745b94, 1048576, 0x2e5873a4, 2097152,
         0x04febb10, 2097152, 0xf3dabd1e, 2097152, 0x935c62f0, 2097152,
         0x81932894, 1048576, 0xbe30612e, 1048576, 0x95170640, 131072,
         0x37f78a9b, 2097152, 0x568b20cf, 2097152},
        {0x22368892, 2097152, 0x86cd307c, 2097152, 0xcdfcc4ca, 2097152,
         0x7a63ccc7, 2097152, 0x751025ce, 2097152, 0x20d3a475, 2097152,
         0xae4c0a88, 2097152, 0x2df3cbcf, 2097152, 0x1ffc6dfa, 2097152,
         0x56675098, 131072, 0x37703f91, 2097152, 0x0142bde8, 2097152,
         0xd07fa5ca, 2097152, 0x24aab4bb, 1048576},
        {0xe86ca4af, 1048576, 0x07a233bc, 4194304, 0x7a413592, 4194304,
         0x8e6440eb, 131072, 0x84bdd9a0, 4194304, 0xac0f261a, 2097152},
        {0x1a5cb56d, 1048576, 0x68f2ed95, 4194304, 0xa6e9aff0, 4194304,
         0x9cfbb22d, 4194304, 0x685efc32, 4194304, 0x7615bc1b, 131072,
         0x7d6ba95f, 4194304, 0x6c33bb5d, 4194304, 0x831ea8c0, 2097152},
        {0xfb7a6bba, 4194304, 0x63492ea6, 4194304, 0x4f97661a, 8388608,
         0xa3afda4f, 8388608, 0x8c3c7502, 8388608, 0x32d5e2e2, 8388608,
         0x6ce085bc, 8388608, 0x05c8dc8e, 8388608, 0x1417b742, 8388608,
         0xd49773cd, 8388608, 0xadeebf40, 524288, 0x76a94127, 8388608,
         0x4ba507f1, 8388608},
    };
    private ChipTable() {}
}
