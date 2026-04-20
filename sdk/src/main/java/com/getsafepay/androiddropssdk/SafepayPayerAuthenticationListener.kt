package com.getsafepay.androiddropssdk

interface SafepayPayerAuthenticationListener {
    fun onPayerAuthenticationSuccess(data: PayerAuthenticationSuccessData) = Unit

    fun onPayerAuthenticationFailure(data: PayerAuthenticationErrorData) = Unit

    fun onPayerAuthenticationRequired(data: PayerAuthenticationData) = Unit

    fun onPayerAuthenticationFrictionless(data: PayerAuthenticationData) = Unit

    fun onPayerAuthenticationUnavailable(data: PayerAuthenticationData) = Unit

    fun onSafepayError(error: SafepayErrorData) = Unit
}
