package top.linkora.module.contract;

import android.os.ParcelFileDescriptor;
import top.linkora.module.contract.ILinkoraEventListener;

/**
 * Frozen Extension Host API (v2) AIDL transport exported by Linkora Core
 * via action "top.linkora.host.v2.BIND". Every method is capability-gated
 * per calling UID + signer grant.
 */
interface ILinkoraHost {
    int protocolVersion();
    String hello(String extensionInfoJson);
    String call(String method, String argsJson);
    ParcelFileDescriptor openStream(String method, String argsJson);
    void subscribe(String eventsCsv, ILinkoraEventListener listener);
    void unsubscribe(ILinkoraEventListener listener);
}
