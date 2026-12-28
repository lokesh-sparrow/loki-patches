/*
 * Copyright (C) 2026 k4z3x0r (https://github.com/k4z3x0r/kazexor-patches)
 * Modified by https://github.com/lokesh-sparrow/loki-patches
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package app.gphotos.patches.theme

import app.gphotos.patches.menu.photosAccountRowPatch
import app.gphotos.patches.shared.Constants.COMPATIBILITY_GPHOTOS
import app.loki.patches.universal.addMenuFlag
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.decode
import app.morphe.patcher.patch.document
import app.morphe.patcher.patch.resourcePatch
import java.io.File
import org.w3c.dom.Element
import java.util.Locale

private const val PHOTOS_AMOLED_FLAG = "app.loki.menu.photosamoled"
private const val PURE_OLED_BLACK = "#ff000000"

private val DARK_SURFACE_ROLE_TOKENS = listOf(
    "background",
    "surface",
    "surface_dim",
    "surface_bright",
    "surface_container",
    "surface_variant",
    "surface_elevation",
)

private val DARK_NAMESPACE_TOKENS = listOf(
    "m3_sys_color_dark_",
    "gm3_sys_color_dark_",
    "gm3_legacy_sys_color_dark_",
    "gm_sys_color_dark_",
    "google_dark_default_color_",
    "design_dark_default_color_",
    "material_dark",
    "cardview_dark_background",
    "color_surface_elevation_plus_",
)

private val NON_SURFACE_GUARD_TOKENS = listOf(
    "on_surface",
    "on_background",
    "inverse_",
    "primary",
    "secondary",
    "tertiary",
    "error",
    "outline",
    "scrim",
    "ripple",
    "text",
    "icon",
    "accent",
    "tint",
    "highlight",
    "button",
    "chip",
    "badge",
)

/**
 * Classifies dark canvas and surface colors by their semantic resource names and, when available,
 * their RGB luminance. Text, icons, accents and other foreground colors are deliberately excluded.
 */
private fun isAmoledEligibleSurfaceColor(
    colorName: String,
    hexValue: String,
    isNightQualifier: Boolean,
): Boolean {
    val name = colorName.trim().lowercase(Locale.ROOT)
    if (name.isEmpty() || NON_SURFACE_GUARD_TOKENS.any { name.contains(it) }) return false

    val isExplicitDarkNamespace = DARK_NAMESPACE_TOKENS.any { name.contains(it) } &&
        DARK_SURFACE_ROLE_TOKENS.any { name.contains(it) }
    val isNightPhotosCanvas = isNightQualifier &&
        name.startsWith("photos_") &&
        (name.contains("daynight_white") || name.contains("editing_background") || name.contains("pager_background"))

    if (!isExplicitDarkNamespace && !isNightPhotosCanvas) return false

    // Resource aliases have no literal luminance to inspect; their semantic dark namespace is sufficient.
    val parsed = parseOpaqueOrTranslucentHex(hexValue) ?: return true
    val luma = relativeLuma(parsed)
    val chroma = channelSpread(parsed)
    return luma <= 0.24 && chroma <= 0.14
}

private fun parseOpaqueOrTranslucentHex(raw: String): Int? {
    val value = raw.trim()
    if (!value.startsWith("#")) return null
    val digits = value.substring(1)
    val parsed = digits.toLongOrNull(16) ?: return null
    return when (digits.length) {
        6 -> (0xFF000000L or parsed).toInt()
        8 -> parsed.toInt()
        else -> null
    }
}

private fun relativeLuma(argb: Int): Double {
    val red = ((argb ushr 16) and 0xFF) / 255.0
    val green = ((argb ushr 8) and 0xFF) / 255.0
    val blue = (argb and 0xFF) / 255.0
    return 0.2126 * red + 0.7152 * green + 0.0722 * blue
}

private fun channelSpread(argb: Int): Double {
    val red = ((argb ushr 16) and 0xFF) / 255.0
    val green = ((argb ushr 8) and 0xFF) / 255.0
    val blue = (argb and 0xFF) / 255.0
    return maxOf(red, maxOf(green, blue)) - minOf(red, minOf(green, blue))
}

/** Lets the Loki Patches screen report whether this patch is present in the installed app. */
private val photosAmoledFlag = resourcePatch {
    execute {
        document("AndroidManifest.xml").use { it.addMenuFlag(PHOTOS_AMOLED_FLAG) }
    }
}

/**
 * AMOLED pure black dark theme, enabled by default.
 *
 * Only semantic dark surface/canvas resources are changed; literal colors must pass a low-luminance
 * neutral check. Light resources, foreground colors and saturated accents remain untouched. PhotosAmoled applies pure
 * black to activity backdrops and system bars only while the app is in Dark Mode.
 */
@Suppress("unused")
val photosAmoledDarkThemePatch = resourcePatch(
    name = "AMOLED pure black dark theme",
    description = "Dynamic semantic-luminance pure #000000 dark surfaces, bars, and gallery backdrops while leaving Light Mode untouched.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_GPHOTOS)
    category("Library tools")
    dependsOn(photosAmoledFlag, photosAccountRowPatch)

    execute {
        decode("res/values/colors.xml", "res/values-night*/colors.xml", "res/values-v*/colors.xml")
        val resDir = get("res")
        if (!resDir.isDirectory) {
            throw PatchException("Google Photos: decoded resources directory missing for AMOLED theme.")
        }

        var transformed = 0
        resDir.walkTopDown()
            .filter { file ->
                file.isFile && file.extension == "xml" &&
                    file.parentFile?.name?.startsWith("values") == true
            }
            .forEach { file: File ->
                if (!file.readText().contains("<color")) return@forEach
                val path = "res/${file.relativeTo(resDir).invariantSeparatorsPath}"
                val isNight = file.parentFile?.name?.contains("-night") == true
                document(path).use { doc ->
                    val colors = doc.getElementsByTagName("color")
                    for (index in 0 until colors.length) {
                        val element = colors.item(index) as? Element ?: continue
                        val name = element.getAttribute("name")
                        val currentValue = element.textContent?.trim().orEmpty()
                        if (currentValue.equals(PURE_OLED_BLACK, ignoreCase = true)) continue
                        if (isAmoledEligibleSurfaceColor(name, currentValue, isNight)) {
                            element.textContent = PURE_OLED_BLACK
                            transformed++
                        }
                    }
                }
            }

        if (transformed == 0) {
            throw PatchException("Google Photos: AMOLED classifier matched no dark surface colors.")
        }
    }
}
