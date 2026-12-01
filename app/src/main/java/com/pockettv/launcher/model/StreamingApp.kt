package com.pockettv.launcher.model

import android.graphics.drawable.Drawable

data class StreamingApp(
    val id: String,
    val name: String,
    val candidatePackages: List<String>,
    val primaryPackage: String,
    val monogram: String,
    val colorStart: Int,
    val colorEnd: Int,
    val isInstalled: Boolean = false,
    val installedPackage: String? = null,
    val icon: Drawable? = null,
    val isCurated: Boolean = true
) {
    val activePackage: String
        get() = installedPackage ?: primaryPackage
}
