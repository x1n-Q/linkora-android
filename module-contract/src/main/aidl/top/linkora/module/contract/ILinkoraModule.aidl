package top.linkora.module.contract;

/** Stable, deliberately small boundary implemented by optional Linkora modules. */
interface ILinkoraModule {
    int protocolVersion();
    String descriptor();
    String call(String request);
}
