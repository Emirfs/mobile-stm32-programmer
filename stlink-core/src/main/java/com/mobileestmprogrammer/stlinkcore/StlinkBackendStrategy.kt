package com.mobileestmprogrammer.stlinkcore

enum class StlinkBackendStrategy {
    AndroidNativeUsb,
    NdkStlinkLibPort,
    CmsisDapFutureBackend,
}

data class BackendDecision(
    val strategy: StlinkBackendStrategy,
    val reason: String,
)

object InitialBackendDecision {
    val value = BackendDecision(
        strategy = StlinkBackendStrategy.NdkStlinkLibPort,
        reason = "Reuse open-source ST-LINK protocol and STM32 flash support first; replace with Android-native implementation only after protocol surface is proven."
    )
}
