package top.linkora.module.contract;

import android.os.ParcelFileDescriptor;
import top.linkora.module.contract.ILinkoraRuntimeListener;

/**
 * Frozen Generic Runtime Protocol (v3) AIDL transport.
 * Core binds this service via action "top.linkora.runtime.v3.BIND".
 * Legacy v2 modules continue using ILinkoraRuntime on "top.linkora.runtime.v2.BIND".
 */
interface ILinkoraGenericRuntime {
    int protocolVersion();
    String descriptor();
    String call(String verb, String requestJson);
    ParcelFileDescriptor openLogStream(String sessionId);
    void setListener(ILinkoraRuntimeListener listener);
}
