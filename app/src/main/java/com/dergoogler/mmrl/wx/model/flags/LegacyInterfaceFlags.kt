package com.dergoogler.mmrl.wx.model.flags

import com.dergoogler.mmrl.wx.util.analytics.FeatureFlags
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@ConsistentCopyVisibility
@Serializable
data class LegacyInterfaceFlagsData internal constructor(
    @SerialName("legacy_moduleinterface") val moduleInterface: Boolean = true,
    @SerialName("legacy_fileinputinterface") val fileInputInterface: Boolean = true,
    @SerialName("legacy_fileoutputinterface") val fileOutputInterface: Boolean = true,
)

object LegacyInterfaceFlags : FeatureFlags<LegacyInterfaceFlagsData>(
    serializer = LegacyInterfaceFlagsData.serializer(),
    defaults = LegacyInterfaceFlagsData(),
)