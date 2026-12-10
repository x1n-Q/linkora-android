package top.linkora.module.contract;

/**
 * Frozen Generic Extension (v3) AIDL transport implemented by extension APKs
 * via action "top.linkora.extension.v3.BIND" for declarative UI contribution actions.
 */
interface ILinkoraGenericExtension {
    int protocolVersion();
    String descriptor();
    String onAction(String actionId, String contextJson);
}
