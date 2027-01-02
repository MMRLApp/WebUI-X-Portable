package com.dergoogler.mmrl.wx.model.flags

import com.dergoogler.mmrl.wx.util.analytics.FeatureFlags
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@ConsistentCopyVisibility
@Serializable
data class CoreFeatureFlagsData internal constructor(
    @SerialName("snowfall") val snowfall: Boolean = false,
    @SerialName("blooddrips") val bloodDrips: Boolean = false,
)

object CoreFeatureFlags : FeatureFlags<CoreFeatureFlagsData>(
    serializer = CoreFeatureFlagsData.serializer(),
    defaults = CoreFeatureFlagsData(),
)