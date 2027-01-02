/*
 * Copyright (C) 2027 Lokesh Sparrow
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package app.gphotos.patches.library

import app.gphotos.patches.declutter.methodsUsing
import app.gphotos.patches.declutter.single
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference

private const val ORIGINAL = "Lapp/loki/extension/PhotosOriginal;"

private fun Instruction.reference() = (this as? ReferenceInstruction)?.reference

/**
 * Move to free storage gets a cloud-only video's exact original (see PhotosOriginal): Photos' video file provider
 * keeps originals apart from other versions in its cache, and does not use a ready-made, possibly re-encoded address.
 */
internal val originalVideoPatch = bytecodePatch {
    execute {
        val anchor = "Unable to get Uri, null download url?"
        val found = methodsUsing(setOf(anchor)).single(anchor, "the video file provider")
        val method = mutableClassDefBy(found.classDef).methods.single {
            it.name == found.method.name && it.parameterTypes == found.method.parameterTypes
        }
        val request = method.parameterTypes.single().toString()
        val size = classDefBy(request).fields.singleOrNull { field ->
            classDefByOrNull(field.type)?.let { type ->
                type.superclass == "Ljava/lang/Enum;" && type.methods.any { m ->
                    m.implementation?.instructions?.any { (it.reference()?.toString()) == "REQUIRE_ORIGINAL_BYTES" } == true
                }
            } == true
        } ?: throw PatchException("The video file provider's request has no size")
        val code = method.implementation!!.instructions.toList()

        // The cache name: the first thing the method makes from the request, before any file is looked up.
        val name = code.indices.firstOrNull { i ->
            code[i].opcode == Opcode.MOVE_RESULT_OBJECT && code[i - 1].opcode == Opcode.INVOKE_STATIC &&
                (code[i - 1].reference() as? MethodReference)?.let { m ->
                    m.returnType == "Ljava/lang/String;" && m.parameterTypes.map { it.toString() } == listOf(request)
                } == true
        } ?: throw PatchException("The video file provider's cache name was not found")
        // The ready-made addresses: an optional feature (looked up by class) that is then null-checked.
        val addresses = code.indices.singleOrNull { i ->
            i > name && code[i].opcode == Opcode.CHECK_CAST && code[i - 1].opcode == Opcode.MOVE_RESULT_OBJECT &&
                code[i + 1].opcode == Opcode.IF_EQZ && code[i - 2].opcode == Opcode.INVOKE_INTERFACE &&
                (code[i - 2].reference() as? MethodReference)?.parameterTypes?.map { it.toString() } == listOf("Ljava/lang/Class;")
        } ?: throw PatchException("The video file provider's ready-made addresses were not found")
        // Both places come before the method's own use of v3.
        val free = 3
        val last = method.implementation!!.registerCount - 3
        val registers = listOf(name, addresses).map { (code[it] as OneRegisterInstruction).registerA }
        if (last < free || registers.any { it >= free }) throw PatchException("The video file provider's registers have changed")

        fun keep(index: Int, register: Int, call: String, type: String, cast: String = type) = method.addInstructions(
            index + 1,
            """
                iget-object v$free, p1, $request->${size.name}:${size.type}
                invoke-static { v$register, v$free }, $ORIGINAL->$call(${type}Ljava/lang/Object;)$type
                move-result-object v$register
                check-cast v$register, $cast
            """,
        )
        // Last to first, so the earlier index stays right.
        keep(addresses, registers[1], "addresses", "Ljava/lang/Object;", (code[addresses].reference() as TypeReference).type)
        keep(name, registers[0], "cacheName", "Ljava/lang/String;")
    }
}
