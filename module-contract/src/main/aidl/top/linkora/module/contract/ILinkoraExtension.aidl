package top.linkora.module.contract;

/** Minimal extension boundary for the modular-platform proof of concept. */
interface ILinkoraExtension {
    int protocolVersion();
    String descriptor();
    String createRuntimeRequest(String request);
    String acceptRuntimeResult(String result);
}
