package top.linkora.module.contract;

/** One-way event callback pushed from a Generic Runtime APK to Linkora Core. */
interface ILinkoraRuntimeListener {
    // Event types: "state.changed", "prepare.progress", "crashed"
    oneway void onEvent(String type, String payloadJson);
}
