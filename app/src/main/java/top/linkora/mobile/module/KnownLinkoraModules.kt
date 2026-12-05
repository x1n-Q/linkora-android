package top.linkora.mobile.module

object KnownLinkoraModules {
    const val SERVER_MANAGEMENT = "top.linkora.extension.pc-control"
}

fun Iterable<LinkoraModuleInspection>.hasReadyModule(moduleId: String): Boolean = any { module ->
    module.state == LinkoraModuleState.Ready &&
        module.trust != LinkoraModuleTrust.Community &&
        module.descriptor?.id == moduleId
}
