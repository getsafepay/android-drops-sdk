package com.getsafepay.androiddropssdk

class SafepayPayerAuthenticationController(
    private val view: SafepayPayerAuthenticationView,
) {
    var listener: SafepayPayerAuthenticationListener?
        get() = view.listener
        set(value) {
            view.listener = value
        }

    fun configure(configuration: SafepayPayerAuthenticationConfiguration) {
        view.configure(configuration)
    }

    fun destroy() {
        view.dispose()
    }
}
