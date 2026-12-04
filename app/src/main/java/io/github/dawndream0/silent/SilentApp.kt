package io.github.dawndream0.silent

import android.app.Application
import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Single place that owns the libxposed service connection (only one listener is allowed). */
object AppServices {

    private val _service = MutableStateFlow<XposedService?>(null)
    val service: StateFlow<XposedService?> = _service.asStateFlow()

    private var initialized = false

    fun init() {
        if (initialized) return
        initialized = true
        XposedServiceHelper.registerListener(object : XposedServiceHelper.OnServiceListener {
            override fun onServiceBind(service: XposedService) {
                _service.value = service
            }

            override fun onServiceDied(service: XposedService) {
                if (_service.value === service) _service.value = null
            }
        })
    }
}

class SilentApp : Application() {
    override fun onCreate() {
        super.onCreate()
        AppCrash.install(this)
        AppServices.init()
    }
}
