package top.linkora.module.contract;

/** Minimal runtime lifecycle for the modular-platform proof of concept. */
interface ILinkoraRuntime {
    int protocolVersion();
    String descriptor();
    String execute(String request);
    String status(String sessionId);
    String stop(String sessionId);
}
