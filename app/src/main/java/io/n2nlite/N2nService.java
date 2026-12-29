package io.n2nlite;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.net.VpnService;
import android.os.Build;
import android.os.ParcelFileDescriptor;
import android.util.Log;

import java.io.File;
import java.io.IOException;
import java.net.InetAddress;

public class N2nService extends VpnService {
    public static final String ACTION_START = "io.n2nlite.action.START";
    public static final String ACTION_STOP = "io.n2nlite.action.STOP";
    public static final String ACTION_STATUS = "io.n2nlite.action.STATUS";
    public static final String EXTRA_STATUS = "status";

    private static final String TAG = "N2nLite";
    private static final String CHANNEL_ID = "n2n";
    private static final int NOTIF_ID = 1;

    /** Last status received from native code; polled by the UI on start. */
    public static volatile String lastStatus = "DISCONNECT";

    private ParcelFileDescriptor vpnInterface;
    private volatile boolean stopping = false;
    private volatile boolean active = false;
    private volatile String lastReportedStatus = "";

    static {
        // Pulls in libedge_v3.so, libuip.so, libslog.so and libcrypto.so as dependencies.
        System.loadLibrary("edge_jni");
    }

    public native boolean startEdge(EdgeCmd cmd);
    public native void stopEdge();
    public native EdgeStatus getEdgeStatus();

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) {
            stopSelf();
            return START_NOT_STICKY;
        }
        String action = intent.getAction();
        if (ACTION_STOP.equals(action)) {
            stopVpn();
            return START_NOT_STICKY;
        }
        if (!ACTION_START.equals(action)) {
            return START_NOT_STICKY;
        }

        if (active) {
            Log.i(TAG, "already connecting/connected; ignoring duplicate start");
            return START_STICKY;
        }
        active = true;
        startForegroundCompat();

        if (!startVpn(intent)) {
            active = false;
            setStatus("FAILED");
            stopVpn();
            return START_NOT_STICKY;
        }
        return START_STICKY;
    }

    private boolean startVpn(Intent intent) {
        try {
            String ip = intent.getStringExtra("ip");
            String netmask = intent.getStringExtra("netmask");
            int prefix = prefixLength(netmask);
            if (prefix <= 0 || prefix > 32) {
                Log.e(TAG, "invalid netmask: " + netmask);
                return false;
            }
            int mtu = intent.getIntExtra("mtu", 1290);
            if (mtu < 576 || mtu > 1500) {
                mtu = 1290;
            }
            String supernode = intent.getStringExtra("supernode");
            if (supernode != null && !supernode.contains(":")) {
                supernode = supernode + ":7777";
            }
            String community = intent.getStringExtra("community");
            String key = intent.getStringExtra("key");
            String mode = intent.getStringExtra("mode");
            String mac = intent.getStringExtra("mac");
            boolean headerEnc = intent.getBooleanExtra("headerEnc", false);

            Builder builder = new Builder();
            builder.setMtu(mtu);
            builder.addAddress(ip, prefix);
            builder.addRoute(networkAddress(ip, prefix), prefix);
            builder.setSession("n2n");
            vpnInterface = builder.establish();
            if (vpnInterface == null) {
                Log.e(TAG, "VpnService.Builder.establish() returned null");
                return false;
            }
            int fd = vpnInterface.detachFd();

            EdgeCmd cmd = new EdgeCmd();
            cmd.edgeType = 3;
            cmd.ipMode = 0;
            cmd.ipAddr = ip;
            cmd.ipNetmask = netmask;
            cmd.supernodes = new String[]{supernode, ""};
            cmd.community = community;
            cmd.devDesc = "n2nlite";
            cmd.macAddr = mac;
            cmd.mtu = mtu;
            cmd.localIP = "";
            cmd.holePunchInterval = 25;
            cmd.reResoveSupernodeIP = true;
            cmd.localPort = 0;
            cmd.allowRouting = false;
            // Keep broadcast/multicast enabled: Android tun2tap uses uIP ARP and needs
            // to receive ARP requests (broadcast) from peers to answer them.
            cmd.dropMuticast = false;
            cmd.httpTunnel = false;
            cmd.traceLevel = 1;
            cmd.vpnFd = fd;
            cmd.gatewayIp = "";
            cmd.dnsServer = "";
            cmd.logPath = new File(getFilesDir(), "n2n.log").getAbsolutePath();
            if ("NONE".equals(mode)) {
                cmd.encKey = "";
                cmd.encryptionMode = "";
            } else {
                cmd.encKey = key;
                cmd.encryptionMode = mode;
            }
            cmd.headerEnc = headerEnc;

            lastReportedStatus = "CONNECTING";
            ApiClient.sendEventAsync(this, "connect_attempt",
                    "Bağlantı denemesi: " + ip,
                    "supernode=" + supernode + " community=" + community + " mode=" + mode);
            boolean ok = startEdge(cmd);
            if (!ok) {
                Log.e(TAG, "startEdge() failed");
                ApiClient.sendEventAsync(this, "error", "startEdge başarısız", "");
                return false;
            }
            return true;
        } catch (Throwable t) {
            Log.e(TAG, "startVpn failed", t);
            ApiClient.sendEventAsync(this, "error", "VPN başlatma hatası",
                    t.getClass().getSimpleName() + ": " + t.getMessage());
            return false;
        }
    }

    /** Called from native code (n2n v3 bootstrap) in SN-assign modes. */
    public int EstablishVpnService(String ip, int prefix) {
        try {
            Builder builder = new Builder();
            builder.setSession("n2n");
            builder.addAddress(ip, prefix);
            builder.addRoute(networkAddress(ip, prefix), prefix);
            vpnInterface = builder.establish();
            if (vpnInterface == null) {
                return -1;
            }
            return vpnInterface.detachFd();
        } catch (Throwable t) {
            Log.e(TAG, "EstablishVpnService failed", t);
            return -1;
        }
    }

    /** Called from native code whenever the edge status changes. */
    public void reportEdgeStatus(EdgeStatus status) {
        if (status == null || status.runningStatus == null) {
            return;
        }
        String s = status.runningStatus.name();
        if (!s.equals(lastReportedStatus)) {
            lastReportedStatus = s;
            if ("CONNECTED".equals(s)) {
                ApiClient.sendEventAsync(this, "connected", "Bağlantı kuruldu", "");
            } else if ("FAILED".equals(s)) {
                ApiClient.sendEventAsync(this, "error", "Bağlantı başarısız", "");
            } else if ("SUPERNODE_DISCONNECT".equals(s)) {
                ApiClient.sendEventAsync(this, "error", "Supernode bağlantısı koptu", "");
            } else if ("DISCONNECT".equals(s)) {
                ApiClient.sendEventAsync(this, "disconnected", "Bağlantı kesildi", "");
            }
        }
        setStatus(s);
        if ("FAILED".equals(s)) {
            stopVpn();
        }
    }

    private void setStatus(String s) {
        lastStatus = s;
        Intent i = new Intent(ACTION_STATUS);
        i.setPackage(getPackageName());
        i.putExtra(EXTRA_STATUS, s);
        sendBroadcast(i);
    }

    private void stopVpn() {
        if (stopping) {
            return;
        }
        stopping = true;
        Thread t = new Thread(() -> {
            try {
                stopEdge();
            } catch (Throwable t2) {
                Log.w(TAG, "stopEdge", t2);
            }
            if (!"DISCONNECT".equals(lastReportedStatus)) {
                lastReportedStatus = "DISCONNECT";
                ApiClient.sendEventAsync(this, "disconnected", "Bağlantı kesildi", "");
            }
            if (vpnInterface != null) {
                try {
                    vpnInterface.close();
                } catch (IOException ignored) {
                }
                vpnInterface = null;
            }
            active = false;
            setStatus("DISCONNECT");
            try {
                if (Build.VERSION.SDK_INT >= 24) {
                    stopForeground(Service.STOP_FOREGROUND_REMOVE);
                } else {
                    stopForeground(true);
                }
            } catch (Throwable ignored) {
            }
            stopSelf();
            stopping = false;
        }, "n2n-stop");
        t.start();
    }

    @Override
    public void onRevoke() {
        stopVpn();
    }

    @Override
    public void onDestroy() {
        if (!stopping) {
            try {
                stopEdge();
            } catch (Throwable ignored) {
            }
            if (vpnInterface != null) {
                try {
                    vpnInterface.close();
                } catch (IOException ignored) {
                }
                vpnInterface = null;
            }
        }
        active = false;
        super.onDestroy();
    }

    private void startForegroundCompat() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_ID, "N2n VPN", NotificationManager.IMPORTANCE_LOW);
            nm.createNotificationChannel(ch);
        }
        Intent activity = new Intent(this, MainActivity.class);
        int piFlags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) {
            piFlags |= PendingIntent.FLAG_IMMUTABLE;
        }
        PendingIntent pi = PendingIntent.getActivity(this, 0, activity, piFlags);
        Notification.Builder nb;
        if (Build.VERSION.SDK_INT >= 26) {
            nb = new Notification.Builder(this, CHANNEL_ID);
        } else {
            nb = new Notification.Builder(this);
        }
        nb.setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("N2n Lite")
                .setContentText("n2n bağlantısı etkin")
                .setContentIntent(pi)
                .setOngoing(true);
        startForeground(NOTIF_ID, nb.build());
    }

    static int prefixLength(String netmask) {
        try {
            byte[] b = InetAddress.getByName(netmask).getAddress();
            if (b.length != 4) {
                return -1;
            }
            int n = 0;
            boolean seenZero = false;
            for (byte value : b) {
                for (int bit = 7; bit >= 0; bit--) {
                    boolean one = ((value >> bit) & 1) == 1;
                    if (one) {
                        if (seenZero) {
                            return -1;
                        }
                        n++;
                    } else {
                        seenZero = true;
                    }
                }
            }
            return n;
        } catch (Exception e) {
            return -1;
        }
    }

    static String networkAddress(String ip, int prefix) {
        try {
            byte[] b = InetAddress.getByName(ip).getAddress();
            int mask = prefix == 0 ? 0 : (0xFFFFFFFF << (32 - prefix));
            int v = ((b[0] & 0xFF) << 24) | ((b[1] & 0xFF) << 16)
                    | ((b[2] & 0xFF) << 8) | (b[3] & 0xFF);
            v &= mask;
            return ((v >>> 24) & 0xFF) + "." + ((v >>> 16) & 0xFF) + "."
                    + ((v >>> 8) & 0xFF) + "." + (v & 0xFF);
        } catch (Exception e) {
            return ip;
        }
    }
}
