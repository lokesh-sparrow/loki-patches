/*
 * Copyright (C) 2026 Lokesh Sparrow
 * Adapted from the Full-Speed Background Network implementation in
 * https://github.com/mjyoke1111/gphotos-ultimate
 * Original project/author: mjyoke1111; original license: GPL-3.0.
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package app.gphotos.patches.network

import app.gphotos.patches.menu.photosAccountRowPatch
import app.gphotos.patches.shared.Constants.COMPATIBILITY_GPHOTOS
import app.loki.patches.universal.addMenuFlag
import app.loki.patches.universal.menuPatch
import app.morphe.patcher.patch.resourcePatch
import org.w3c.dom.Element

/** Adds the non-exported transfer service and its alarm/notification receiver to Google Photos. */
private val fullSpeedNetworkManifest = resourcePatch {
    execute {
        document("AndroidManifest.xml").use { document ->
            val manifest = document.documentElement
            val application = document.getElementsByTagName("application").item(0) as Element
            val permissions = (0 until manifest.getElementsByTagName("uses-permission").length)
                .mapNotNull { (manifest.getElementsByTagName("uses-permission").item(it) as? Element)
                    ?.getAttribute("android:name") }
                .toSet()

            for (permission in listOf(
                "android.permission.WAKE_LOCK",
                "android.permission.ACCESS_WIFI_STATE",
                "android.permission.ACCESS_NETWORK_STATE",
                "android.permission.FOREGROUND_SERVICE",
                "android.permission.FOREGROUND_SERVICE_DATA_SYNC",
            )) {
                if (permission !in permissions) {
                    manifest.appendChild(document.createElement("uses-permission").apply {
                        setAttribute("android:name", permission)
                    })
                }
            }

            fun ensureComponent(tag: String, name: String, foregroundType: String? = null) {
                val components = application.getElementsByTagName(tag)
                for (index in 0 until components.length) {
                    if ((components.item(index) as? Element)?.getAttribute("android:name") == name) return
                }
                application.appendChild(document.createElement(tag).apply {
                    setAttribute("android:name", name)
                    setAttribute("android:exported", "false")
                    if (foregroundType != null) setAttribute("android:foregroundServiceType", foregroundType)
                })
            }

            ensureComponent("service", "app.loki.extension.FullSpeedNetworkService", "dataSync")
            ensureComponent("receiver", "app.loki.extension.FullSpeedScheduleReceiver")
            document.addMenuFlag("app.loki.menu.fullspeednetwork")
        }
    }
}

/**
 * Full-Speed Background Network, enabled by default.
 *
 * Google Photos keeps a foreground data-sync service while the feature is active. Optional Wi-Fi/CPU locks,
 * schedule windows, timed boosts and Wi-Fi/charging guards are controlled from Loki Patches > Network.
 */
@Suppress("unused")
val fullSpeedNetworkPatch = resourcePatch(
    name = "Full-Speed Background Network (Google Photos)",
    description = "Keeps Photos at foreground priority for background transfers; high-performance Wi-Fi/CPU locks, schedules, timed boosts and guards.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_GPHOTOS)
    category("Backup")
    dependsOn(menuPatch, fullSpeedNetworkManifest, photosAccountRowPatch)
}
