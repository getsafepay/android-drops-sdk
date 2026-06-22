package com.getsafepay.androiddropssdk

data class BillingAddress(
    val street1: String,
    val street2: String? = null,
    val city: String,
    val state: String? = null,
    val postalCode: String? = null,
    val country: String,
)

data class AuthorizationOptions(
    val doCapture: Boolean = false,
    val doCardOnFile: Boolean = false,
)

data class SafepayPayerAuthenticationConfiguration(
    val environment: SafepayEnvironment,
    val authToken: String,
    val tracker: String,
    val deviceDataCollectionJWT: String,
    val deviceDataCollectionURL: String,
    val billing: BillingAddress? = null,
    val authorizationOptions: AuthorizationOptions = AuthorizationOptions(),
    val user: String? = null,
)

data class PayerAuthenticationData(
    val tracker: String,
    val requestId: String? = null,
    val errorMessage: String? = null,
)

data class PayerAuthenticationErrorData(
    val tracker: String,
    val requestId: String? = null,
    val error: String,
)

data class PayerAuthenticationSuccessData(
    val tracker: String,
    val requestId: String? = null,
    val paymentMethod: String? = null,
    val authorization: String? = null,
)

data class SafepayErrorData(
    val message: String? = null,
    val status: Int? = null,
    val raw: String,
)
