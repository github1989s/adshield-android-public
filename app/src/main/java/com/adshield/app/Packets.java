package com.adshield.app;

/** Builds IPv4 / IPv6 UDP packets for DNS replies sent back into the tunnel. */
final class Packets {

    private Packets() {}

    /** Builds an IP+UDP packet answering the original query and writes it into the tunnel. */
    static byte[] buildReply(byte[] req, int version, byte[] dns) {
        byte[] out;
        if (version == 4) {
            int ihl = (req[0] & 0xF) * 4;
            int total = 20 + 8 + dns.length;
            out = new byte[total];
            out[0] = 0x45;
            put16(out, 2, total);
            out[6] = 0x40; // don't fragment
            out[8] = 64;   // TTL
            out[9] = 17;   // UDP
            System.arraycopy(req, 16, out, 12, 4); // src = original dst
            System.arraycopy(req, 12, out, 16, 4); // dst = original src
            put16(out, 10, checksum(out, 0, 20, 0));
            put16(out, 20, u16(req, ihl + 2));
            put16(out, 22, u16(req, ihl));
            put16(out, 24, 8 + dns.length);
            // UDP checksum 0 = not used (allowed for IPv4)
            System.arraycopy(dns, 0, out, 28, dns.length);
        } else {
            int udpLen = 8 + dns.length;
            out = new byte[40 + udpLen];
            out[0] = 0x60;
            put16(out, 4, udpLen);
            out[6] = 17;
            out[7] = 64;
            System.arraycopy(req, 24, out, 8, 16);
            System.arraycopy(req, 8, out, 24, 16);
            put16(out, 40, u16(req, 42));
            put16(out, 42, u16(req, 40));
            put16(out, 44, udpLen);
            System.arraycopy(dns, 0, out, 48, dns.length);
            // pseudo-header sum: addresses + length + next header
            long sum = 0;
            for (int i = 8; i < 40; i += 2) sum += u16(out, i);
            sum += udpLen + 17;
            int c = checksum(out, 40, udpLen, sum);
            put16(out, 46, c == 0 ? 0xFFFF : c);
        }
        return out;
    }

    private static int checksum(byte[] b, int off, int len, long sum) {
        int i = off;
        int end = off + len;
        for (; i + 1 < end; i += 2) sum += ((b[i] & 0xFF) << 8) | (b[i + 1] & 0xFF);
        if (i < end) sum += (b[i] & 0xFF) << 8;
        while ((sum >> 16) != 0) sum = (sum & 0xFFFF) + (sum >> 16);
        return (int) (~sum & 0xFFFF);
    }

    static int u16(byte[] b, int o) {
        return ((b[o] & 0xFF) << 8) | (b[o + 1] & 0xFF);
    }

    private static void put16(byte[] b, int o, int v) {
        b[o] = (byte) (v >> 8);
        b[o + 1] = (byte) v;
    }
}
