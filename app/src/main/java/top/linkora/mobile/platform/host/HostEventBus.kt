package top.linkora.mobile.platform.host

import top.linkora.module.contract.ILinkoraEventListener
import top.linkora.module.contract.LinkoraHostCapabilities
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Fans out Core platform events (`project.changed`, `runtime.state`,
 * `runtime.crashed`, `tunnel.state`) to subscribed extension listeners with
 * strict per-subscriber capability filtering and dead-binder pruning.
 */
object HostEventBus {
    private data class Subscription(
        val packageName: String,
        val events: Set<String>,
        val listener: ILinkoraEventListener,
        val grantedCapabilitiesProvider: () -> Set<String>,
    )

    private val subscriptions = CopyOnWriteArrayList<Subscription>()

    fun subscribe(
        packageName: String,
        events: Set<String>,
        listener: ILinkoraEventListener,
        grantedCapabilitiesProvider: () -> Set<String>,
    ) {
        unsubscribe(listener)
        if (events.isEmpty()) return
        subscriptions.add(
            Subscription(
                packageName = packageName,
                events = events,
                listener = listener,
                grantedCapabilitiesProvider = grantedCapabilitiesProvider,
            ),
        )
    }

    fun unsubscribe(listener: ILinkoraEventListener) {
        val targetBinder = listener.asBinder()
        subscriptions.removeIf { it.listener.asBinder() == targetBinder }
    }

    fun dropPackage(packageName: String) {
        subscriptions.removeIf { it.packageName == packageName }
    }

    fun publish(eventType: String, payloadJson: String) {
        val requiredCap = LinkoraHostCapabilities.requiredForEvent(eventType) ?: return
        subscriptions.forEach { sub ->
            if (eventType !in sub.events) return@forEach
            val granted = sub.grantedCapabilitiesProvider()
            if (requiredCap !in granted) return@forEach
            runCatching {
                sub.listener.onEvent(eventType, payloadJson)
            }.onFailure {
                subscriptions.remove(sub)
            }
        }
    }
}
