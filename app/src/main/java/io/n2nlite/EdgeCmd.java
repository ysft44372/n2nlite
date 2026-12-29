package io.n2nlite;

/**
 * Parameter object read by the JNI layer (edge_jni.c). Field names and types
 * MUST match the GetFieldID() calls in edge_jni.c exactly.
 */
public class EdgeCmd {
    public int edgeType;          // 3 = n2n v3
    public int ipMode;            // 0 = static
    public String ipAddr;
    public String ipNetmask;
    public String[] supernodes;   // [0] primary, [1] optional backup
    public String community;
    public String devDesc;
    public String encKey;
    public String encKeyFile;
    public String macAddr;
    public int mtu;
    public String localIP;
    public int holePunchInterval;
    public boolean reResoveSupernodeIP;
    public int localPort;
    public boolean allowRouting;
    public boolean dropMuticast;
    public boolean httpTunnel;
    public int traceLevel;
    public int vpnFd;
    public String gatewayIp;
    public String dnsServer;
    public String logPath;
    public String encryptionMode;
    public boolean headerEnc;
}
