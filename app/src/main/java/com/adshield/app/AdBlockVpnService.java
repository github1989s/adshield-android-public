package com.adshield.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.VpnService;
import android.os.Build;
import android.os.ParcelFileDescriptor;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructPollfd;

import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;

/**
 * A local, on-device "VPN" that only captures DNS lookups. Nothing leaves the phone through
 * a remote server. Lookups for ad/tracker domains get a "does not exist" answer; everything
 * else is forwarded to the normal DNS server.
 */
public class AdBlockVpnService extends VpnService implements Runnable {

    public static final String ACTION_START = "com.adshield.app.START";
    public static final String ACTION_STOP = "com.adshield.app.STOP";

    private static final String CHANNEL_ID = "adshield";
    private static final int NOTIFICATION_ID = 1;

    // Fake addresses that exist only inside the tunnel.
    private static final String VPN_ADDR4 = "10.111.222.2";
    private static final String DNS_ADDR4 = "10.111.222.1";
    private static final String VPN_ADDR6 = "fd00:a5:a5:a5::2";
    private static final String DNS_ADDR6 = "fd00:a5:a5:a5::1";

    // Status shared with the screen.
    public static volatile boolean running = false;
    public static final AtomicLong blockedCount = new AtomicLong();
    public static final AtomicLong totalCount = new AtomicLong();
    private static final ArrayDeque<String> recent = new ArrayDeque<>();

    private volatile Thread worker;
    private volatile ParcelFileDescriptor tun;
    private FileOutputStream tunOut;
    private ExecutorService pool;
    private volatile List<InetAddress> upstream = new ArrayList<>();
    private ConnectivityManager.NetworkCallback netCallback;
    private final DnsCache cache = new DnsCache();

    public static List<String> recentBlocked() {
        synchronized (recent) {
            return new ArrayList<>(recent);
        }
    }

    private static void addRecent(String d) {
        synchronized (recent) {
            recent.remove(d);
            recent.addFirst(d);
            while (recent.size() > 30) recent.removeLast();
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : null;
        if (ACTION_STOP.equals(action)) {
            Prefs.setEnabled(this, false);
            shutdown();
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
            return START_NOT_STICKY;
        }
        // ACTION_START, always-on VPN (android.net.VpnService) or restart after being killed.
        Prefs.setEnabled(this, true);
        startForegroundNotification();
        if (worker == null) {
            Thread t = new Thread(this, "AdShield-VPN");
            worker = t;
            t.start();
        }
        return START_STICKY;
    }

    @Override
    public void onRevoke() {
        // Another VPN took over or the user turned it off in system settings.
        Prefs.setEnabled(this, false);
        shutdown();
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    @Override
    public void onDestroy() {
        shutdown();
        super.onDestroy();
    }

    private void shutdown() {
        Thread t = worker;
        worker = null;
        if (t != null) t.interrupt();
        running = false;
    }

    // ---------------------------------------------------------------- notification

    private void startForegroundNotification() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CHANNEL_ID) == null) {
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_ID, getString(R.string.channel_name), NotificationManager.IMPORTANCE_LOW);
            ch.setShowBadge(false);
            nm.createNotificationChannel(ch);
        }
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stop = PendingIntent.getService(this, 1,
                new Intent(this, AdBlockVpnService.class).setAction(ACTION_STOP),
                PendingIntent.FLAG_IMMUTABLE);

        Notification n = new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_shield)
                .setContentTitle(getString(R.string.notif_title))
                .setContentText(getString(R.string.notif_text))
                .setContentIntent(open)
                .setOngoing(true)
                .addAction(new Notification.Action.Builder(null, getString(R.string.stop), stop).build())
                .build();

        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(NOTIFICATION_ID, n);
        }
    }

    // ---------------------------------------------------------------- main loop

    @Override
    public void run() {
        try {
            if (Blocklist.size() == 0) Blocklist.load(this);
            findUpstreamDns();

            Builder b = new Builder()
                    .setSession(getString(R.string.app_name))
                    .setMtu(1500)
                    .addAddress(VPN_ADDR4, 32)
                    .addDnsServer(DNS_ADDR4)
                    .addRoute(DNS_ADDR4, 32);
            try {
                b.addAddress(VPN_ADDR6, 128).addDnsServer(DNS_ADDR6).addRoute(DNS_ADDR6, 128);
            } catch (Exception ignored) {
                // Some devices have no IPv6 support; IPv4 alone still works.
            }
            if (Build.VERSION.SDK_INT >= 29) b.setMetered(false);
            // AdShield's own browser blocks ads itself, so it skips the tunnel (faster).
            // This also lets us see the phone's real network to pick DNS servers.
            try {
                b.addDisallowedApplication(getPackageName());
            } catch (Exception ignored) {
            }
            b.setBlocking(false);
            b.setConfigureIntent(PendingIntent.getActivity(this, 0,
                    new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE));

            tun = b.establish();
            if (tun == null) { // permission was revoked
                Prefs.setEnabled(this, false);
                stopSelf();
                return;
            }
            running = true;
            watchNetwork();
            pool = Executors.newFixedThreadPool(24);
            FileInputStream in = new FileInputStream(tun.getFileDescriptor());
            tunOut = new FileOutputStream(tun.getFileDescriptor());
            byte[] buf = new byte[32767];

            StructPollfd pfd = new StructPollfd();
            pfd.fd = tun.getFileDescriptor();
            pfd.events = (short) OsConstants.POLLIN;

            while (worker == Thread.currentThread()) {
                pfd.revents = 0;
                int r = Os.poll(new StructPollfd[]{pfd}, 1000);
                if (r <= 0 || (pfd.revents & OsConstants.POLLIN) == 0) continue;
                int len = in.read(buf);
                if (len > 0) handlePacket(buf, len);
            }
        } catch (Exception e) {
            // Tunnel closed or failed; fall through to cleanup.
        } finally {
            running = false;
            unwatchNetwork();
            cache.clear();
            if (pool != null) pool.shutdownNow();
            try {
                if (tun != null) tun.close();
            } catch (Exception ignored) {
            }
            tun = null;
            if (worker == Thread.currentThread()) worker = null;
        }
    }

    /** Uses the phone's normal DNS servers (Wi-Fi / mobile) with public fallbacks. */
    private void findUpstreamDns() {
        LinkProperties lp = null;
        try {
            ConnectivityManager cm = getSystemService(ConnectivityManager.class);
            Network net = cm.getActiveNetwork();
            lp = net != null ? cm.getLinkProperties(net) : null;
        } catch (Exception ignored) {
        }
        setUpstream(lp);
    }

    private void setUpstream(LinkProperties lp) {
        List<InetAddress> list = new ArrayList<>();
        if (lp != null) {
            for (InetAddress a : lp.getDnsServers()) {
                String h = a.getHostAddress();
                if (h != null && !h.startsWith("10.111.222.") && !h.startsWith("fd00:a5")) list.add(a);
            }
        }
        // IPv4 servers first: they work on every network.
        list.sort((a, b) -> Boolean.compare(!(a instanceof Inet4Address), !(b instanceof Inet4Address)));
        try {
            list.add(InetAddress.getByName("1.1.1.1"));
            list.add(InetAddress.getByName("8.8.8.8"));
        } catch (Exception ignored) {
        }
        upstream = list;
        cache.clear(); // answers from the old network may not be valid anymore
    }

    /** Follows Wi-Fi <-> mobile data changes so lookups never wait on a dead DNS server. */
    private void watchNetwork() {
        try {
            ConnectivityManager cm = getSystemService(ConnectivityManager.class);
            netCallback = new ConnectivityManager.NetworkCallback() {
                @Override
                public void onLinkPropertiesChanged(Network network, LinkProperties lp) {
                    setUpstream(lp);
                }
            };
            cm.registerDefaultNetworkCallback(netCallback);
        } catch (Exception ignored) {
            netCallback = null;
        }
    }

    private void unwatchNetwork() {
        if (netCallback == null) return;
        try {
            getSystemService(ConnectivityManager.class).unregisterNetworkCallback(netCallback);
        } catch (Exception ignored) {
        }
        netCallback = null;
    }

    // ---------------------------------------------------------------- packet handling

    private void handlePacket(byte[] pkt, int len) {
        int version = (pkt[0] >> 4) & 0xF;
        int udp;
        if (version == 4) {
            int ihl = (pkt[0] & 0xF) * 4;
            if (len < ihl + 8 || (pkt[9] & 0xFF) != 17) return;
            udp = ihl;
        } else if (version == 6) {
            if (len < 48 || (pkt[6] & 0xFF) != 17) return;
            udp = 40;
        } else {
            return;
        }
        int dstPort = Packets.u16(pkt, udp + 2);
        if (dstPort != 53) return;
        int payload = udp + 8;
        int dnsLen = Math.min(Packets.u16(pkt, udp + 4) - 8, len - payload);
        if (dnsLen < 12) return;

        byte[] header = new byte[payload];
        System.arraycopy(pkt, 0, header, 0, payload);
        byte[] query = new byte[dnsLen];
        System.arraycopy(pkt, payload, query, 0, dnsLen);

        int[] qEnd = new int[1];
        String name = Dns.readQuestionName(query, qEnd);
        if (name == null) return;
        totalCount.incrementAndGet();

        if (Blocklist.isBlocked(name)) {
            blockedCount.incrementAndGet();
            addRecent(name);
            writeReply(header, version, Dns.blockedResponse(query, qEnd[0]));
            return;
        }

        byte[] cached = cache.get(query, qEnd[0]);
        if (cached != null) {
            writeReply(header, version, cached);
            return;
        }

        int questionEnd = qEnd[0];
        ExecutorService p = pool;
        if (p == null) return;
        try {
            p.execute(() -> forward(header, version, query, questionEnd));
        } catch (Exception ignored) {
        }
    }

    /** Asks up to 3 DNS servers at the same time and uses the first answer (fast and reliable). */
    private void forward(byte[] header, int version, byte[] query, int questionEnd) {
        List<InetAddress> servers = upstream;
        for (int attempt = 0; attempt < 2; attempt++) {
            try (DatagramSocket s = new DatagramSocket()) {
                protect(s); // this socket bypasses our own tunnel
                s.setSoTimeout(attempt == 0 ? 2000 : 3000);
                int sent = 0;
                for (InetAddress server : servers) {
                    if (sent >= 3) break;
                    try {
                        s.send(new DatagramPacket(query, query.length, server, 53));
                        sent++;
                    } catch (Exception ignored) {
                        // e.g. IPv6 server while on an IPv4-only network
                    }
                }
                if (sent == 0) return;
                byte[] resp = new byte[4096];
                while (true) {
                    DatagramPacket rp = new DatagramPacket(resp, resp.length);
                    s.receive(rp); // throws on timeout
                    if (rp.getLength() < 12 || resp[0] != query[0] || resp[1] != query[1]) continue;
                    byte[] data = new byte[rp.getLength()];
                    System.arraycopy(resp, 0, data, 0, data.length);
                    cache.put(query, questionEnd, data);
                    writeReply(header, version, data);
                    return;
                }
            } catch (Exception e) {
                // timed out: try once more
            }
        }
    }

    private void writeReply(byte[] req, int version, byte[] dns) {
        byte[] out = Packets.buildReply(req, version, dns);
        FileOutputStream o = tunOut;
        if (o == null) return;
        synchronized (this) {
            try {
                o.write(out);
            } catch (Exception ignored) {
            }
        }
    }
}
