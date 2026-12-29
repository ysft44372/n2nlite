package io.n2nlite;

/** Status object created by the JNI layer. Do not rename package/fields. */
public class EdgeStatus {
    public enum RunningStatus {
        CONNECTING,
        CONNECTED,
        SUPERNODE_DISCONNECT,
        DISCONNECT,
        FAILED
    }

    public RunningStatus runningStatus;
}
