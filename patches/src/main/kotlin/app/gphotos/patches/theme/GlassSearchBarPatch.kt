/*
 * Copyright (C) 2027 Lokesh Sparrow
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package app.gphotos.patches.theme

import app.gphotos.patches.declutter.methodsUsing
import app.gphotos.patches.declutter.single
import app.morphe.patcher.StringComparisonType
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.SwitchPayload
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference

private const val GLASS = "Lapp/loki/extension/LokiGlass;"
private const val COLOR = "searchBarBackgroundColor"
private const val FUNCTION = "Lkotlin/jvm/functions/Function1;"

private fun Method.code(): List<Instruction> = implementation?.instructions?.toList() ?: emptyList()
private fun Instruction.method() = (this as? ReferenceInstruction)?.reference as? MethodReference
private fun Instruction.field() = (this as? ReferenceInstruction)?.reference as? FieldReference
private fun Instruction.string() = ((this as? ReferenceInstruction)?.reference as? StringReference)?.string
private fun MethodReference.parameters() = parameterTypes.map { it.toString() }
private fun MethodReference.smali() = "$definingClass->$name(${parameters().joinToString("")})$returnType"

/**
 * The search page's bar as glass. Compose draws it, so there is no view to hang the glass on: the bar's fill is asked
 * from LokiGlass, which answers "none" and puts the glass behind, and the bar reports its place to it.
 */
internal val glassSearchBarPatch = bytecodePatch {
    execute {
        glassSearchBar()
    }
}

private fun BytecodePatchContext.glassSearchBar() {
    fun missing(what: String): Nothing = throw PatchException("The search bar's code has changed: $what")

    // fun Bar(modifier, 4 flags, onClick, content, composer, 2 ints), which animates a colour by this name.
    val found = methodsUsing(setOf(COLOR)).single(COLOR, "the search bar")
    val owner = found.type
    val bar = found.method
    if (bar.parameterTypes.size != 10 || bar.returnType != "V") missing("the bar")
    val modifier = bar.parameterTypes.first().toString()
    val composer = bar.parameterTypes[7].toString()
    val code = bar.code()

    // modifier.background(color), the only one in it
    val paint = code.indices.singleOrNull { i ->
        code[i].opcode == Opcode.INVOKE_STATIC && code[i].method()?.let {
            it.parameters() == listOf(modifier, "J") && it.returnType == modifier
        } == true && code[i - 1].opcode == Opcode.MOVE_RESULT_WIDE
    } ?: missing("its fill")
    val call = code[paint] as FiveRegisterInstruction
    val chain = call.registerC
    val color = call.registerD
    val free = (code[paint + 1] as OneRegisterInstruction).registerA
    if (free == chain || free == color || free == color + 1) missing("its registers")
    val composerRegister = code.drop(paint).firstNotNullOfOrNull { i ->
        (i as? FiveRegisterInstruction)?.takeIf { i.opcode == Opcode.INVOKE_INTERFACE && i.method()?.definingClass == composer }?.registerC
    } ?: missing("its composer")

    val view = localView()
    val read = classDefBy(composer).methods.singleOrNull { m ->
        m.returnType == "Ljava/lang/Object;" && m.parameterTypes.map { it.toString() } == listOf(view.type)
    } ?: missing("reading the view")
    val (bounds, rect) = boundsInRoot()
    val placed = onPlaced(modifier, bounds.parameters().single())

    val sides = rect.fields.filter { it.type == "F" }.map { it.name }.sorted()
    if (sides.size != 4) missing("its bounds")

    mutableClassDefBy(owner).methods.single { it.name == bar.name && it.parameterTypes == bar.parameterTypes }.addInstructions(
        paint,
        """
            sget-object v$free, ${view.definingClass}->${view.name}:${view.type}
            invoke-interface { v$composerRegister, v$free }, $composer->${read.name}(${view.type})Ljava/lang/Object;
            move-result-object v$free
            invoke-static { v$free, v$color, v${color + 1} }, $GLASS->searchFill(Ljava/lang/Object;J)J
            move-result-wide v$color
            invoke-static { v$free }, $GLASS->searchPlace(Ljava/lang/Object;)Ljava/lang/Object;
            move-result-object v$free
            check-cast v$free, $FUNCTION
            invoke-static { v$chain, v$free }, ${placed.smali()}
            move-result-object v$chain
        """,
    )

    val stubs = mutableClassDefBy(GLASS).methods
    stubs.single { it.name == "box" }.addInstructions(
        0,
        """
            check-cast p0, ${bounds.parameters().single()}
            invoke-static { p0 }, ${bounds.smali()}
            move-result-object p0
            return-object p0
        """,
    )
    // Compose's Rect keeps its sides in the order its text names them: left, top, right, bottom.
    listOf("left", "top", "right", "bottom").zip(sides).forEach { (side, field) ->
        stubs.single { it.name == side && it.parameterTypes.size == 1 }.addInstructions(
            0,
            """
                check-cast p0, ${rect.type}
                iget p0, p0, ${rect.type}->$field:F
                return p0
            """,
        )
    }
}

/** Compose's LocalView: the value whose "not present" error says "LocalView" is that class's n-th. */
private fun BytecodePatchContext.localView(): FieldReference {
    fun missing(): Nothing = throw PatchException("Compose's LocalView was not found")
    for (errors in classDefByStrings("LocalView", StringComparisonType.EQUALS)) for (method in errors.methods) {
        val code = method.code()
        val at = code.indexOfFirst { it.string() == "LocalView" }
        if (at < 0) continue
        val holder = code.drop(at).firstNotNullOfOrNull { it.method()?.takeIf { m -> m.parameters() == listOf("Ljava/lang/String;") } } ?: continue
        val offsets = code.runningFold(0) { sum, i -> sum + i.codeUnits }
        val switch = code.indexOfFirst { it.opcode == Opcode.PACKED_SWITCH }
        if (switch < 0) continue
        val table = code[offsets.indexOf(offsets[switch] + (code[switch] as OffsetInstruction).codeOffset)] as SwitchPayload
        // The case that holds the error: the one starting last before it.
        val case = table.switchElements.filter { offsets[switch] + it.offset <= offsets[at] }.maxByOrNull { it.offset }?.key ?: continue
        val made = classDefBy(holder.definingClass).methods.single { it.name == "<clinit>" }.code()
        val new = made.indices.singleOrNull { i ->
            made[i].method()?.let { it.name == "<init>" && it.definingClass == errors.type } == true &&
                (made[i - 1] as? NarrowLiteralInstruction)?.narrowLiteral == case
        } ?: continue
        return made.drop(new).firstNotNullOfOrNull { i -> i.field()?.takeIf { _ -> i.opcode == Opcode.SPUT_OBJECT } } ?: missing()
    }
    missing()
}

/** Compose's LayoutCoordinates.boundsInRoot(): the bounds in the root that the coordinates' own search finds. */
private fun BytecodePatchContext.boundsInRoot(): Pair<MethodReference, ClassDef> {
    val rect = classDefByStrings("Rect.fromLTRB(", StringComparisonType.EQUALS).singleOrNull { c ->
        c.fields.count { it.type == "F" } == 4
    } ?: throw PatchException("Compose's Rect was not found")
    var found: MethodReference? = null
    classDefForEach { c ->
        if (found != null || c.methods.count { it.returnType == rect.type && it.parameterTypes.size == 1 } != 2) return@classDefForEach
        c.methods.forEach { m ->
            val calls = m.code().mapNotNull { it.method() }
            if (m.returnType == rect.type && m.parameterTypes.size == 1 && calls.size == 2) {
                val (root, box) = calls
                val layout = m.parameterTypes.single().toString()
                if (root.definingClass == c.type && root.returnType == layout && root.parameters() == listOf(layout) &&
                    box.definingClass == layout && box.parameters() == listOf(layout, "Z")
                ) found = m
            }
        }
    }
    return (found ?: throw PatchException("Compose's boundsInRoot was not found")) to rect
}

/** Compose's Modifier.onGloballyPositioned { }: its node only hands the [layout] to the function. */
private fun BytecodePatchContext.onPlaced(modifier: String, layout: String): MethodReference {
    val nodes = HashSet<String>()
    classDefForEach { c ->
        if (c.fields.count() == 1 && c.fields.single().type == FUNCTION && c.methods.count() == 2 &&
            c.methods.any { m -> m.parameterTypes.map { it.toString() } == listOf(layout) && m.code().any { it.method()?.definingClass == FUNCTION } }
        ) nodes += c.type
    }
    val elements = HashSet<String>()
    classDefForEach { c ->
        if (c.fields.count() == 1 && c.fields.single().type == FUNCTION &&
            c.methods.any { m -> m.code().any { it.opcode == Opcode.NEW_INSTANCE && (it as ReferenceInstruction).reference.toString() in nodes } }
        ) elements += c.type
    }
    var found: MethodReference? = null
    classDefForEach { c ->
        c.methods.forEach { m ->
            if (m.returnType == modifier && m.parameterTypes.map { it.toString() } == listOf(modifier, FUNCTION) &&
                m.code().let { code -> code.size < 8 && code.any { it.opcode == Opcode.NEW_INSTANCE && (it as ReferenceInstruction).reference.toString() in elements } }
            ) found = m
        }
    }
    return found ?: throw PatchException("Compose's onGloballyPositioned was not found")
}
