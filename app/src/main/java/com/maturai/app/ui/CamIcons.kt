package com.maturai.app.ui

import androidx.annotation.DrawableRes
import com.maturai.app.R

object CamIcons {
    private val camIdRegex = Regex("^(?:cam[-_ ]?)?(\\d+)$", RegexOption.IGNORE_CASE)

    private val icons = intArrayOf(
        R.drawable.ic_cam_1,
        R.drawable.ic_cam_2,
        R.drawable.ic_cam_3,
        R.drawable.ic_cam_4,
        R.drawable.ic_cam_5,
        R.drawable.ic_cam_6,
        R.drawable.ic_cam_7,
        R.drawable.ic_cam_8,
        R.drawable.ic_cam_9,
        R.drawable.ic_cam_10
    )

    @DrawableRes
    fun forCamera(number: Int): Int {
        val index = (number - 1).coerceIn(0, icons.lastIndex)
        return icons[index]
    }

    @DrawableRes
    fun forCameraIdOrNull(camId: String): Int? {
        val trimmed = camId.trim()
        val num = trimmed.toIntOrNull()
            ?: camIdRegex.matchEntire(trimmed)?.groupValues?.getOrNull(1)?.toIntOrNull()
            ?: return null
        return if (num in 1..icons.size) icons[num - 1] else null
    }
}
