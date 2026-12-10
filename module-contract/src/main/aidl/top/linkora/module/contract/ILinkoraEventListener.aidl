package top.linkora.module.contract;

/** One-way event callback pushed from Linkora Core to subscribed extensions. */
interface ILinkoraEventListener {
    // Event types: "project.changed", "runtime.state", "runtime.crashed", "tunnel.state"
    oneway void onEvent(String type, String payloadJson);
}
