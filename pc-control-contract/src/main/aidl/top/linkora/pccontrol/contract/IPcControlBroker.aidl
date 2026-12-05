// Versioned Binder contract between the PC Control extension and the main app.
// Authorization is enforced by the broker before any argument of these methods
// is read. Payloads are pcc/1 wire strings from PcControlWire; the transport
// payloads are pct/1 strings from the transport package.
package top.linkora.pccontrol.contract;

interface IPcControlBroker {
    int protocolVersion();
    String hello(String clientInfo);
    String capabilities();

    // Phase 3: one local transport request, forwarded by the extension.
    // `request` is a pct/1 server-request envelope; the reply is a pct/1
    // server-response envelope. The extension never sees a device secret.
    String transport(String request);

    // Browser-panel request from the signed Android extension. Unlike
    // transport(), this has no separately paired PC identity: enabling Server
    // Management on the phone is the authorization boundary.
    String panel(String request);

    // Phase 3: listener lifecycle from the extension (started, stopped, error).
    // `state` is a pct/1 envelope; the reply is an empty string.
    String transportState(String state);
}
