// SPDX-License-Identifier: GPL-3.0-only
package io.github.dalibuds

import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper
import kotlinx.coroutines.flow.MutableStateFlow

/** The manager connection is independent of whether any of the target apps have started. */
internal object ModuleStatus {
    val service = MutableStateFlow<XposedService?>(null)

    init {
        XposedServiceHelper.registerListener(object : XposedServiceHelper.OnServiceListener {
            override fun onServiceBind(service: XposedService) {
                ModuleStatus.service.value = service
            }

            override fun onServiceDied(service: XposedService) {
                ModuleStatus.service.compareAndSet(service, null)
            }
        })
    }

    fun scope(): Set<String>? = try {
        service.value?.scope?.toSet()
    } catch (_: RuntimeException) {
        null
    }
}
