package com.adshield.app;

/** Tiny helpers for reading a DNS question and building a "blocked" answer. */
final class Dns {

    private Dns() {}

    /** Returns the queried name (e.g. "ads.example.com"); qEnd[0] = offset after the question. */
    static String readQuestionName(byte[] q, int[] qEnd) {
        int qdCount = ((q[4] & 0xFF) << 8) | (q[5] & 0xFF);
        if (qdCount < 1) return null;
        StringBuilder sb = new StringBuilder();
        int i = 12;
        while (true) {
            if (i >= q.length) return null;
            int l = q[i] & 0xFF;
            if (l == 0) {
                i++;
                break;
            }
            if ((l & 0xC0) != 0) return null; // compression is not used in queries
            if (i + 1 + l > q.length) return null;
            if (sb.length() > 0) sb.append('.');
            for (int k = 0; k < l; k++) sb.append((char) (q[i + 1 + k] & 0xFF));
            i += 1 + l;
        }
        if (i + 4 > q.length) return null; // QTYPE + QCLASS
        qEnd[0] = i + 4;
        return sb.length() == 0 ? null : sb.toString();
    }

    /** A copy of the query turned into an NXDOMAIN ("no such domain") response. */
    static byte[] blockedResponse(byte[] q, int qEnd) {
        byte[] r = new byte[qEnd];
        System.arraycopy(q, 0, r, 0, qEnd);
        r[2] = (byte) (0x80 | (q[2] & 0x79)); // QR=1, keep opcode + RD
        r[3] = (byte) 0x83;                    // RA=1, RCODE=3 (NXDOMAIN)
        r[4] = 0; r[5] = 1;                    // 1 question
        r[6] = 0; r[7] = 0;                    // 0 answers
        r[8] = 0; r[9] = 0;
        r[10] = 0; r[11] = 0;
        return r;
    }
}
