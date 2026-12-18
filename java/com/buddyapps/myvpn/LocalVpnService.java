package com.buddyapps.myvpn;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.VpnService;
import android.os.Build;
import android.os.ParcelFileDescriptor;
import android.util.Log;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructPollfd;
import java.io.FileDescriptor;

import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;

/**
 * A local VpnService: it owns a tun device that only carries DNS traffic.
 * Queries are answered by this app; blocked names get 0.0.0.0, the rest are
 * forwarded to a public resolver over a protected socket. No remote server.
 */
public class LocalVpnService extends VpnService implements Runnable {

    public static final String ACTION_START = "com.buddyapps.myvpn.action.START";
    public static final String ACTION_STOP = "com.buddyapps.myvpn.action.STOP";
    public static final String ACTION_RESTART = "com.buddyapps.myvpn.action.RESTART";

    private static final String CHANNEL_ID = "myvpn_status";
    private static final int NOTIF_ID = 1;

    private static final String TUN_IP = "10.111.222.2";
    private static final String FAKE_DNS = "10.111.222.1";
    private static final String[] UPSTREAMS = {"1.1.1.1", "8.8.8.8"};

    private static final int MAX_LOG = 500;

    // --- state shared with MainActivity (polled from the UI thread) ---
    public static volatile boolean connected = false;
    public static volatile String lastError = null;
    private static final String TAG = "MyVPN";
    public static final AtomicLong totalQueries = new AtomicLong();
    public static final AtomicLong blockedQueries = new AtomicLong();
    private static final List<String> recentBlocked = new ArrayList<>();
    private static final Object logLock = new Object();

    public static List<String> getRecentBlocked() {
        synchronized (logLock) {
            return new ArrayList<>(recentBlocked);
        }
    }

    public static void resetStats() {
        totalQueries.set(0);
        blockedQueries.set(0);
        synchronized (logLock) {
            recentBlocked.clear();
        }
    }

    // --- tunnel state ---
    private volatile boolean active = false;
    private ParcelFileDescriptor tun;
    private FileInputStream in;
    private FileOutputStream out;
    private final Object writeLock = new Object();
    private Thread reader;
    private ExecutorService workers;

    @Override
    public void onCreate() {
        super.onCreate();
        Blocklist.init(this);
        Stats.init(this);
        createChannel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        Log.i(TAG, "onStartCommand action=" + action + " active=" + active);
        if (ACTION_STOP.equals(action)) {
            stopTunnel();
            return START_NOT_STICKY;
        }
        if (ACTION_RESTART.equals(action)) {
            if (active) {
                restartTunnel();
            } else {
                startTunnel();
            }
            return START_NOT_STICKY;
        }
        if (!active) {
            startTunnel();
        }
        return START_NOT_STICKY;
    }

    private void startTunnel() {
        lastError = null;
        Blocklist.init(this);
        resetStats();
        Log.i(TAG, "startTunnel: blocklist size=" + Blocklist.size());
        try {
            Builder b = new Builder();
            b.setSession("MyVPN");
            b.setMtu(1500);
            b.addAddress(TUN_IP, 32);
            b.addDnsServer(FAKE_DNS);
            b.addRoute(FAKE_DNS, 32);
            SharedPreferences sp = getSharedPreferences(Blocklist.PREFS, Context.MODE_PRIVATE);
            boolean only = sp.getBoolean(AppRules.KEY_ONLY, false);
            Set<String> apps = sp.getStringSet(AppRules.KEY_APPS, null);
            boolean restricted = false;
            if (only && apps != null && !apps.isEmpty()) {
                for (String pkg : new HashSet<>(apps)) {
                    if (pkg == null || pkg.equals(getPackageName())) {
                        continue;
                    }
                    try {
                        b.addAllowedApplication(pkg);
                        restricted = true;
                    } catch (Exception ignored) {
                        // app was uninstalled in the meantime
                    }
                }
                Log.i(TAG, "only selected apps: " + (restricted ? "allowed list set" : "none valid"));
            }
            if (!restricted) {
                try {
                    // Our own lookups must not loop back into the tunnel.
                    b.addDisallowedApplication(getPackageName());
                } catch (Exception ignored) {
                }
            }
            ParcelFileDescriptor fd = b.establish();
            Log.i(TAG, "establish() returned " + fd);
            if (fd == null) {
                lastError = "establish() returned null";
                connected = false;
                stopSelf();
                return;
            }
            tun = fd;
            in = new FileInputStream(fd.getFileDescriptor());
            out = new FileOutputStream(fd.getFileDescriptor());
            active = true;
            connected = true;
            workers = Executors.newFixedThreadPool(4);
            Log.i(TAG, "tunnel established, starting foreground + reader");
            startForegroundSafe();
            reader = new Thread(this, "myvpn-reader");
            reader.start();
            Log.i(TAG, "reader started");
        } catch (Throwable e) {
            Log.e(TAG, "startTunnel failed", e);
            lastError = e.getClass().getSimpleName() + ": " + e.getMessage();
            connected = false;
            active = false;
            closeTun();
            stopSelf();
        }
    }

    /** Rebuild the tunnel in place (used when the per-app selection changes). */
    private synchronized void restartTunnel() {
        Log.i(TAG, "restartTunnel()");
        active = false;
        connected = false;
        closeTun();
        ExecutorService w = workers;
        workers = null;
        if (w != null) {
            w.shutdownNow();
        }
        Thread r = reader;
        reader = null;
        if (r != null && r != Thread.currentThread()) {
            try {
                r.join(1500);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        }
        try {
            stopForeground(true);
        } catch (Exception ignored) {
        }
        Stats.flush();
        startTunnel();
    }

    private synchronized void stopTunnel() {
        Log.i(TAG, "stopTunnel() active=" + active + " from=" + Thread.currentThread().getName());
        Stats.flush();
        active = false;
        connected = false;
        closeTun();
        ExecutorService w = workers;
        workers = null;
        if (w != null) {
            w.shutdownNow();
        }
        Thread r = reader;
        reader = null;
        if (r != null && r != Thread.currentThread()) {
            try {
                r.join(1500);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        }
        try {
            stopForeground(true);
        } catch (Exception ignored) {
        }
        stopSelf();
    }

    private void closeTun() {
        synchronized (writeLock) {
            try {
                if (tun != null) {
                    tun.close();
                }
            } catch (Exception ignored) {
            }
            tun = null;
            in = null;
            out = null;
        }
    }

    @Override
    public void onRevoke() {
        Log.w(TAG, "onRevoke()");
        stopTunnel();
    }

    @Override
    public void onDestroy() {
        Log.i(TAG, "onDestroy()");
        stopTunnel();
        super.onDestroy();
    }

    // ------------------------------------------------------------------
    // tun reader
    // ------------------------------------------------------------------

    @Override
    public void run() {
        byte[] buf = new byte[32767];
        FileInputStream src = in;
        ParcelFileDescriptor t = tun;
        FileDescriptor fdObj = t == null ? null : t.getFileDescriptor();
        StructPollfd[] pfds = new StructPollfd[]{new StructPollfd()};
        if (fdObj != null) {
            pfds[0].fd = fdObj;
            pfds[0].events = (short) OsConstants.POLLIN;
        }
        try {
            while (active && src != null && fdObj != null) {
                pfds[0].revents = 0;
                int pr = Os.poll(pfds, 1000);
                if (pr <= 0) {
                    continue;
                }
                short rev = pfds[0].revents;
                if ((rev & (OsConstants.POLLNVAL | OsConstants.POLLERR | OsConstants.POLLHUP)) != 0) {
                    Log.w(TAG, "reader: poll revents=" + rev + " active=" + active);
                    break;
                }
                if ((rev & OsConstants.POLLIN) == 0) {
                    continue;
                }
                int n = src.read(buf);
                if (n < 0) {
                    Log.w(TAG, "reader: read returned " + n + " active=" + active);
                    break;
                }
                if (n == 0) {
                    continue;
                }
                if (n >= 28) {
                    handlePacket(buf, n);
                }
            }
        } catch (Throwable e) {
            Log.e(TAG, "reader failed (active=" + active + ")", e);
        }
        Log.i(TAG, "reader loop ended, active=" + active);
        if (active && reader == Thread.currentThread()) {
            stopTunnel();
        }
    }

    private void handlePacket(byte[] buf, int n) {
        int vihl = buf[0] & 0xFF;
        if ((vihl >> 4) != 4) {
            return; // IPv6 and anything else: not ours
        }
        int ihl = (vihl & 0x0F) * 4;
        if (ihl < 20 || n < ihl + 8) {
            return;
        }
        if ((buf[9] & 0xFF) != 17) {
            return; // UDP only
        }
        // destination must be our fake resolver
        if ((buf[16] & 0xFF) != 10 || (buf[17] & 0xFF) != 111
                || (buf[18] & 0xFF) != 222 || (buf[19] & 0xFF) != 1) {
            return;
        }
        int srcPort = ((buf[ihl] & 0xFF) << 8) | (buf[ihl + 1] & 0xFF);
        int dstPort = ((buf[ihl + 2] & 0xFF) << 8) | (buf[ihl + 3] & 0xFF);
        if (dstPort != 53) {
            return;
        }
        int udpLen = ((buf[ihl + 4] & 0xFF) << 8) | (buf[ihl + 5] & 0xFF);
        if (udpLen < 8 || ihl + udpLen > n) {
            return;
        }
        int dnsLen = udpLen - 8;
        if (dnsLen < 12) {
            return;
        }
        byte[] query = new byte[dnsLen];
        System.arraycopy(buf, ihl + 8, query, 0, dnsLen);
        if ((query[2] & 0x80) != 0) { // already a response
            return;
        }
        byte[] clientIp = new byte[]{buf[12], buf[13], buf[14], buf[15]};

        final byte[] fQuery = query;
        final byte[] fIp = clientIp;
        final int fPort = srcPort;
        ExecutorService w = workers;
        if (w == null) {
            return;
        }
        try {
            w.execute(new Runnable() {
                @Override
                public void run() {
                    processQuery(fQuery, fIp, fPort);
                }
            });
        } catch (Exception ignored) {
            // pool shut down
        }
    }

    // ------------------------------------------------------------------
    // DNS
    // ------------------------------------------------------------------

    private void processQuery(byte[] query, byte[] clientIp, int clientPort) {
        totalQueries.incrementAndGet();
        String name = null;
        int qtype = 0;
        try {
            int qdcount = ((query[4] & 0xFF) << 8) | (query[5] & 0xFF);
            if (qdcount == 1) {
                StringBuilder sb = new StringBuilder();
                int i = 12;
                boolean ok = false;
                while (i < query.length) {
                    int len = query[i] & 0xFF;
                    if (len == 0) {
                        i++;
                        ok = true;
                        break;
                    }
                    if ((len & 0xC0) != 0 || i + 1 + len > query.length) {
                        break;
                    }
                    if (sb.length() > 0) {
                        sb.append('.');
                    }
                    sb.append(new String(query, i + 1, len, StandardCharsets.US_ASCII));
                    i += 1 + len;
                }
                if (ok && i + 4 <= query.length) {
                    name = sb.toString();
                    qtype = ((query[i] & 0xFF) << 8) | (query[i + 1] & 0xFF);
                }
            }
        } catch (Exception ignored) {
        }

        if (name == null) {
            Stats.recordQuery(false, null);
            forward(query, clientIp, clientPort);
            return;
        }

        if (Blocklist.isBlocked(name)) {
            blockedQueries.incrementAndGet();
            Stats.recordQuery(true, name);
            addRecentBlocked(name);
            byte[] resp = buildBlockedResponse(query, qtype);
            if (resp != null) {
                writeResponse(resp, clientIp, clientPort);
            }
            return;
        }
        Stats.recordQuery(false, null);
        forward(query, clientIp, clientPort);
    }

    private static void addRecentBlocked(String name) {
        synchronized (logLock) {
            recentBlocked.remove(name);
            recentBlocked.add(0, name);
            while (recentBlocked.size() > MAX_LOG) {
                recentBlocked.remove(recentBlocked.size() - 1);
            }
        }
    }

    private void forward(byte[] query, byte[] clientIp, int clientPort) {
        for (String upstream : UPSTREAMS) {
            DatagramSocket socket = null;
            try {
                socket = new DatagramSocket();
                protect(socket);
                socket.setSoTimeout(3500);
                InetAddress addr = InetAddress.getByName(upstream);
                socket.connect(addr, 53);
                socket.send(new DatagramPacket(query, query.length));
                byte[] buf = new byte[4096];
                DatagramPacket packet = new DatagramPacket(buf, buf.length);
                socket.receive(packet);
                byte[] resp = new byte[packet.getLength()];
                System.arraycopy(buf, 0, resp, 0, resp.length);
                if (resp.length >= 12) {
                    writeResponse(resp, clientIp, clientPort);
                }
                return;
            } catch (Exception ignored) {
                // timeout or unreachable: try the next resolver
            } finally {
                if (socket != null) {
                    socket.close();
                }
            }
        }
        byte[] fail = buildErrorResponse(query, 2); // SERVFAIL
        if (fail != null) {
            writeResponse(fail, clientIp, clientPort);
        }
    }

    /** NOERROR with A 0.0.0.0 (or an empty answer for AAAA / other types). */
    private static byte[] buildBlockedResponse(byte[] query, int qtype) {
        try {
            int questionEnd = questionEnd(query);
            if (questionEnd < 0) {
                return null;
            }
            boolean withA = (qtype == 1);
            int dnsLen = questionEnd + (withA ? 16 : 0);
            byte[] out = new byte[dnsLen];
            out[0] = query[0];
            out[1] = query[1];
            out[2] = (byte) (0x80 | (query[2] & 0x01) | 0x80); // QR, RD copied, RA
            out[3] = 0;
            out[4] = 0;
            out[5] = 1; // QDCOUNT
            out[6] = 0;
            out[7] = (byte) (withA ? 1 : 0); // ANCOUNT
            System.arraycopy(query, 12, out, 12, questionEnd - 12);
            if (withA) {
                int p = questionEnd;
                out[p] = (byte) 0xC0;
                out[p + 1] = 0x0C;      // pointer to the question name
                out[p + 2] = 0;
                out[p + 3] = 1;         // TYPE A
                out[p + 4] = 0;
                out[p + 5] = 1;         // CLASS IN
                out[p + 6] = 0;
                out[p + 7] = 0;
                out[p + 8] = 0;
                out[p + 9] = 60;        // TTL 60s
                out[p + 10] = 0;
                out[p + 11] = 4;        // RDLENGTH
                // 0.0.0.0
            }
            return out;
        } catch (Exception e) {
            return null;
        }
    }

    private static byte[] buildErrorResponse(byte[] query, int rcode) {
        try {
            int questionEnd = questionEnd(query);
            if (questionEnd < 0) {
                return null;
            }
            byte[] out = new byte[questionEnd];
            System.arraycopy(query, 0, out, 0, questionEnd);
            out[2] = (byte) (0x80 | (query[2] & 0x01));
            out[3] = (byte) (0x80 | (rcode & 0x0F)); // RA + rcode
            out[6] = 0;
            out[7] = 0; // ANCOUNT
            out[8] = 0;
            out[9] = 0; // NSCOUNT
            out[10] = 0;
            out[11] = 0; // ARCOUNT
            return out;
        } catch (Exception e) {
            return null;
        }
    }

    private static int questionEnd(byte[] query) {
        int i = 12;
        while (i < query.length) {
            int len = query[i] & 0xFF;
            if (len == 0) {
                i++;
                return (i + 4 <= query.length) ? i + 4 : -1;
            }
            if ((len & 0xC0) != 0) {
                return -1;
            }
            i += 1 + len;
        }
        return -1;
    }

    /** Wrap a DNS message in IPv4 + UDP, from our fake resolver back to the app. */
    private void writeResponse(byte[] dns, byte[] clientIp, int clientPort) {
        try {
            int udpLen = 8 + dns.length;
            int totalLen = 20 + udpLen;
            byte[] p = new byte[totalLen];
            p[0] = 0x45;
            p[1] = 0;
            p[2] = (byte) ((totalLen >> 8) & 0xFF);
            p[3] = (byte) (totalLen & 0xFF);
            p[6] = 0x40; // don't fragment
            p[8] = 64;   // TTL
            p[9] = 17;   // UDP
            p[12] = 10;
            p[13] = 111;
            p[14] = (byte) 222;
            p[15] = 1;   // source = fake resolver
            p[16] = clientIp[0];
            p[17] = clientIp[1];
            p[18] = clientIp[2];
            p[19] = clientIp[3];
            int ipSum = checksum(p, 0, 20, 0);
            p[10] = (byte) ((ipSum >> 8) & 0xFF);
            p[11] = (byte) (ipSum & 0xFF);

            p[20] = 0;
            p[21] = 53;
            p[22] = (byte) ((clientPort >> 8) & 0xFF);
            p[23] = (byte) (clientPort & 0xFF);
            p[24] = (byte) ((udpLen >> 8) & 0xFF);
            p[25] = (byte) (udpLen & 0xFF);
            System.arraycopy(dns, 0, p, 28, dns.length);

            int pseudo = (((p[12] & 0xFF) << 8) | (p[13] & 0xFF))
                    + (((p[14] & 0xFF) << 8) | (p[15] & 0xFF))
                    + (((p[16] & 0xFF) << 8) | (p[17] & 0xFF))
                    + (((p[18] & 0xFF) << 8) | (p[19] & 0xFF))
                    + 17 + udpLen;
            int udpSum = checksum(p, 20, udpLen, pseudo);
            if (udpSum == 0) {
                udpSum = 0xFFFF;
            }
            p[26] = (byte) ((udpSum >> 8) & 0xFF);
            p[27] = (byte) (udpSum & 0xFF);

            synchronized (writeLock) {
                if (out != null) {
                    out.write(p, 0, totalLen);
                }
            }
        } catch (Throwable e) {
            Log.w(TAG, "writeResponse failed: " + e);
        }
    }

    private static int checksum(byte[] b, int off, int len, int initial) {
        long sum = initial;
        int i = off;
        int end = off + len;
        while (i + 1 < end) {
            sum += ((b[i] & 0xFF) << 8) | (b[i + 1] & 0xFF);
            i += 2;
        }
        if (i < end) {
            sum += (b[i] & 0xFF) << 8;
        }
        while ((sum >> 16) != 0) {
            sum = (sum & 0xFFFF) + (sum >> 16);
        }
        return (int) (~sum) & 0xFFFF;
    }

    // ------------------------------------------------------------------
    // notification
    // ------------------------------------------------------------------

    private void createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) {
                NotificationChannel ch = new NotificationChannel(
                        CHANNEL_ID, "VPN status", NotificationManager.IMPORTANCE_LOW);
                ch.setShowBadge(false);
                nm.createNotificationChannel(ch);
            }
        }
    }

    private void startForegroundSafe() {
        try {
            Intent open = new Intent(this, MainActivity.class);
            PendingIntent pi = PendingIntent.getActivity(this, 0, open,
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            Notification.Builder nb = Build.VERSION.SDK_INT >= 26
                    ? new Notification.Builder(this, CHANNEL_ID)
                    : new Notification.Builder(this);
            nb.setSmallIcon(R.drawable.ic_stat_vpn)
                    .setContentTitle("MyVPN is on")
                    .setContentText("Ads and trackers are blocked locally")
                    .setContentIntent(pi)
                    .setOngoing(true)
                    .setCategory(Notification.CATEGORY_SERVICE);
            startForeground(NOTIF_ID, nb.build());
        } catch (Throwable e) {
            Log.e(TAG, "startForeground failed", e);
        }
    }
}
