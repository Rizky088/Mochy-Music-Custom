package com.mochyy.mochymusic.canvas

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class CanvasArtwork(
    val name: String? = null,
    val artist: String? = null,
    @SerialName("albumId")
    val albumId: String? = null,
    val albumName: String? = null,
    val static: String? = null,
    val animated: String? = null,
    val videoUrl: String? = null,
    val tallAnimated: String? = null,
) {
    val preferredAnimationUrl: String?
        get() = animated ?: tallAnimated ?: videoUrl

    fun animationUrl(preferTall: Boolean): String? =
        if (preferTall) (tallAnimated ?: animated ?: videoUrl) else (animated ?: tallAnimated ?: videoUrl)
}
