/*
 * Adapted from the Google Photos 4K media-cap patch in KazeXor Patches:
 * https://github.com/k4z3x0r/kazexor-patches
 * Copyright (C) 2026 Lokesh Sparrow
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package app.gphotos.patches.media

import app.gphotos.patches.shared.Constants.COMPATIBILITY_GPHOTOS
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction51l
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.WideLiteralInstruction

private const val LEGACY_200_MIB_BYTES = 200L * 1024L * 1024L
private const val EXTENDED_10_GIB_BYTES = 10L * 1024L * 1024L * 1024L

private val SKIP_SIZE_CAP_PREFIXES = listOf(
    "Lapp/loki/",
    "Lkotlin/",
    "Lkotlinx/",
    "Landroidx/",
    "Landroid/",
    "Lcom/google/common/",
    "Lokhttp3/",
    "Lorg/",
    "Ldalvik/",
    "Ljava/",
)

/**
 * Replaces Google Photos' legacy 200 MiB client-side media-size checks with a 10 GiB threshold.
 *
 * Only constants that feed a size comparison or wide-value write shortly afterwards are changed. Loki's own
 * extension and bundled platform/library classes are excluded so unrelated size limits remain untouched.
 */
@Suppress("unused")
val liftMediaCapPatch = bytecodePatch(
    name = "Lift 200 MiB media cap to 10 GiB (4K)",
    description = "Raises legacy 200 MiB client-side media size thresholds to 10 GiB so large " +
        "4K/60fps local videos back up smoothly.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_GPHOTOS)
    category("Backup")

    execute {
        val ownerTypes = mutableListOf<String>()
        classDefForEach { cls ->
            if (SKIP_SIZE_CAP_PREFIXES.any { cls.type.startsWith(it) }) return@classDefForEach

            val containsCap = cls.methods.any { method ->
                method.implementation?.instructions?.any {
                    it is WideLiteralInstruction && it.wideLiteral == LEGACY_200_MIB_BYTES
                } == true
            }
            if (containsCap) ownerTypes += cls.type
        }

        var replacements = 0
        for (ownerType in ownerTypes) {
            val mutableClass = mutableClassDefBy(ownerType)
            for (method in mutableClass.methods) {
                val instructions = method.implementation?.instructions?.toList() ?: continue
                for (index in instructions.indices) {
                    val instruction = instructions[index]
                    if (instruction !is WideLiteralInstruction ||
                        instruction.wideLiteral != LEGACY_200_MIB_BYTES
                    ) continue

                    val register = (instruction as? OneRegisterInstruction)?.registerA ?: continue
                    val feedsSizeCheck = (index + 1 until minOf(instructions.size, index + 8)).any { next ->
                        instructions[next].opcode in setOf(
                            Opcode.CMP_LONG,
                            Opcode.RETURN_WIDE,
                            Opcode.SPUT_WIDE,
                            Opcode.IPUT_WIDE,
                        )
                    }
                    if (feedsSizeCheck) {
                        method.replaceInstruction(
                            index,
                            BuilderInstruction51l(Opcode.CONST_WIDE, register, EXTENDED_10_GIB_BYTES),
                        )
                        replacements++
                    }
                }
            }
        }

        if (replacements == 0) {
            throw PatchException("Google Photos: no legacy 200 MiB media-size checks found")
        }
    }
}
