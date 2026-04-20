package com.getsafepay.androiddropssdk

enum class SafepayEnvironment(val baseUrl: String) {
    LOCAL("http://10.0.2.2:3000/drops"),
    DEVELOPMENT("https://dev.api.getsafepay.com/drops"),
    SANDBOX("https://sandbox.api.getsafepay.com/drops"),
    PRODUCTION("https://getsafepay.com/drops");
}
