package com.pockettv.launcher.model

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color

object AppCatalog {

    private data class CuratedDef(
        val id: String,
        val name: String,
        val packages: List<String>,
        val monogram: String,
        val startHex: String,
        val endHex: String
    )

    private val curatedDefinitions = listOf(
        CuratedDef(
            id = "netflix",
            name = "Netflix",
            packages = listOf("com.netflix.mediaclient", "com.netflix.ninja"),
            monogram = "NETFLIX",
            startHex = "#B91C1C",
            endHex = "#450A0A"
        ),
        CuratedDef(
            id = "disney",
            name = "Disney+",
            packages = listOf("com.disney.disneyplus"),
            monogram = "Disney+",
            startHex = "#1D4ED8",
            endHex = "#0B1D4D"
        ),
        CuratedDef(
            id = "youtube",
            name = "YouTube",
            packages = listOf("com.google.android.youtube.tv", "com.google.android.youtube"),
            monogram = "YouTube",
            startHex = "#DC2626",
            endHex = "#7F1D1D"
        ),
        CuratedDef(
            id = "prime",
            name = "Prime Video",
            packages = listOf("com.amazon.avod.thirdpartyclient", "com.amazon.amazonvideo.livingroom"),
            monogram = "prime",
            startHex = "#0284C7",
            endHex = "#0C2D48"
        ),
        CuratedDef(
            id = "max",
            name = "Max",
            packages = listOf("com.wbd.stream", "com.hbo.hbonow", "com.hbo.android.app"),
            monogram = "max",
            startHex = "#2563EB",
            endHex = "#1E1B4B"
        ),
        CuratedDef(
            id = "spotify",
            name = "Spotify",
            packages = listOf("com.spotify.tv.android", "com.spotify.music"),
            monogram = "Spotify",
            startHex = "#16A34A",
            endHex = "#052E16"
        ),
        CuratedDef(
            id = "crunchyroll",
            name = "Crunchyroll",
            packages = listOf("com.crunchyroll.crunchyroid"),
            monogram = "CR",
            startHex = "#EA580C",
            endHex = "#7C2D12"
        ),
        CuratedDef(
            id = "paramount",
            name = "Paramount+",
            packages = listOf("com.cbs.ott", "com.cbs.ca"),
            monogram = "P+",
            startHex = "#1E40AF",
            endHex = "#0F172A"
        ),
        CuratedDef(
            id = "pluto",
            name = "Pluto TV",
            packages = listOf("tv.pluto.android"),
            monogram = "pluto",
            startHex = "#CA8A04",
            endHex = "#3F2A05"
        ),
        CuratedDef(
            id = "twitch",
            name = "Twitch",
            packages = listOf("tv.twitch.android.app"),
            monogram = "twitch",
            startHex = "#7C3AED",
            endHex = "#2E1065"
        ),
        CuratedDef(
            id = "plex",
            name = "Plex",
            packages = listOf("com.plexapp.android"),
            monogram = "plex",
            startHex = "#D97706",
            endHex = "#27272A"
        ),
        CuratedDef(
            id = "vlc",
            name = "VLC Player",
            packages = listOf("org.videolan.vlc"),
            monogram = "VLC",
            startHex = "#F97316",
            endHex = "#431407"
        )
    )

    fun loadStreamingCatalog(context: Context, loadIcons: Boolean = true): List<StreamingApp> {
        val pm = context.packageManager
        return curatedDefinitions.map { def ->
            var matchedPkg: String? = null
            var iconDrawable: android.graphics.drawable.Drawable? = null

            for (pkg in def.packages) {
                val launchIntent = pm.getLaunchIntentForPackage(pkg)
                if (launchIntent != null) {
                    matchedPkg = pkg
                    if (loadIcons) {
                        iconDrawable = runCatching { pm.getApplicationIcon(pkg) }.getOrNull()
                    }
                    break
                }
            }

            StreamingApp(
                id = def.id,
                name = def.name,
                candidatePackages = def.packages,
                primaryPackage = def.packages.first(),
                monogram = def.monogram,
                colorStart = Color.parseColor(def.startHex),
                colorEnd = Color.parseColor(def.endHex),
                isInstalled = matchedPkg != null,
                installedPackage = matchedPkg,
                icon = iconDrawable,
                isCurated = true
            )
        }
    }

    fun loadAllInstalledApps(context: Context, loadIcons: Boolean = true): List<StreamingApp> {
        val pm = context.packageManager
        val mainIntent = Intent(Intent.ACTION_MAIN, null).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        val selfPkg = context.packageName

        val resolved = pm.queryIntentActivities(mainIntent, PackageManager.MATCH_ALL)
        val seen = HashSet<String>()
        val result = mutableListOf<StreamingApp>()

        val fallbackPalettes = listOf(
            "#312E81" to "#1E1B4B",
            "#1E3A5F" to "#0F172A",
            "#3B0764" to "#1E1B4B",
            "#134E4A" to "#042F2E",
            "#3F3F46" to "#18181B"
        )

        for (info in resolved) {
            val pkg = info.activityInfo?.packageName ?: continue
            if (pkg == selfPkg || !seen.add(pkg)) continue

            val label = info.loadLabel(pm)?.toString()?.trim().orEmpty().ifEmpty { pkg }
            val icon = if (loadIcons) runCatching { info.loadIcon(pm) }.getOrNull() else null
            val palette = fallbackPalettes[kotlin.math.abs(pkg.hashCode()) % fallbackPalettes.size]

            result.add(
                StreamingApp(
                    id = pkg,
                    name = label,
                    candidatePackages = listOf(pkg),
                    primaryPackage = pkg,
                    monogram = label.take(2).uppercase(),
                    colorStart = Color.parseColor(palette.first),
                    colorEnd = Color.parseColor(palette.second),
                    isInstalled = true,
                    installedPackage = pkg,
                    icon = icon,
                    isCurated = false
                )
            )
        }

        return result.sortedBy { it.name.lowercase() }
    }
}
