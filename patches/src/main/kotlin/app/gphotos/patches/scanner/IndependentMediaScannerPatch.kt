/*
 * Adapted from GPhotos-MediaScanner:
 * https://github.com/hmy0901/GPhotos-MediaScanner
 * Licensed under GPL-3.0; see the repository NOTICE.
 */

package app.gphotos.patches.scanner

import app.gphotos.patches.shared.Constants.COMPATIBILITY_GPHOTOS
import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.booleanOption
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.patch.resourcePatch
import app.morphe.patcher.patch.stringOption
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.formats.Instruction35c
import com.android.tools.smali.dexlib2.iface.instruction.formats.Instruction3rc
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import java.util.logging.Logger
import org.w3c.dom.Element

private const val EXTENSION_PACKAGE_PREFIX = "Lapp/loki/extension/gphotos/mediascanner/"
private const val CONFIG_CLASS = "Lapp/loki/extension/gphotos/mediascanner/MediaScannerConfig;"
private const val BRIDGE_CLASS = "Lapp/loki/extension/gphotos/mediascanner/MediaStoreBridge;"
private const val CONTENT_RESOLVER_CLASS = "Landroid/content/ContentResolver;"

private val PATCH_LOGGER = Logger.getLogger("IndependentMediaScannerPatch")

private val INTERCEPTED_RESOLVER_SIGNATURES = setOf(
    // ContentResolver.query overloads
    "query(Landroid/net/Uri;[Ljava/lang/String;Ljava/lang/String;[Ljava/lang/String;Ljava/lang/String;)Landroid/database/Cursor;",
    "query(Landroid/net/Uri;[Ljava/lang/String;Ljava/lang/String;[Ljava/lang/String;Ljava/lang/String;Landroid/os/CancellationSignal;)Landroid/database/Cursor;",
    "query(Landroid/net/Uri;[Ljava/lang/String;Landroid/os/Bundle;Landroid/os/CancellationSignal;)Landroid/database/Cursor;",
    // ContentResolver stream & descriptor overloads
    "openInputStream(Landroid/net/Uri;)Ljava/io/InputStream;",
    "openFileDescriptor(Landroid/net/Uri;Ljava/lang/String;)Landroid/os/ParcelFileDescriptor;",
    "openFileDescriptor(Landroid/net/Uri;Ljava/lang/String;Landroid/os/CancellationSignal;)Landroid/os/ParcelFileDescriptor;",
    "openAssetFileDescriptor(Landroid/net/Uri;Ljava/lang/String;)Landroid/content/res/AssetFileDescriptor;",
    "openAssetFileDescriptor(Landroid/net/Uri;Ljava/lang/String;Landroid/os/CancellationSignal;)Landroid/content/res/AssetFileDescriptor;",
    // ContentResolver MIME type lookup
    "getType(Landroid/net/Uri;)Ljava/lang/String;",
)

@Suppress("unused")
val independentMediaScannerPatch = bytecodePatch(
    name = "Independent media scanner",
    description = "Finds local photos and videos on storage and SAF, even when MediaStore is empty or stale; " +
        "scans in the background and supports files over 200 MB.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_GPHOTOS)
    category("Backup")
    extendWith("extensions/extension.mpe")

    val bypass200MbLimitOption = booleanOption(
        key = "bypass200MbLimit",
        default = true,
        title = "Bypass 200MB backup file size limit",
        description = "Raises hardcoded 200 MiB (209715200 bytes) backup/upload file size limits to 10 GiB. Gracefully skips the bytecode size hook if the target APK uses server-side flags instead of a hardcoded constant.",
    )

    val customScanRootsOption = stringOption(
        key = "customScanRoots",
        default = "",
        title = "Custom scan folders (optional)",
        description = "Semicolon- or newline-separated absolute directory paths to scan in background workers (e.g., /storage/usb0/DVR;/storage/sdcard1/Dashcam).",
    )

    dependsOn(
        resourcePatch {
            execute {
                document("AndroidManifest.xml").use { document ->
                    val manifestNode = document.getElementsByTagName("manifest").item(0) as? Element
                        ?: return@use
                    val permissions = document.getElementsByTagName("uses-permission")
                    val hasManageAllFiles = (0 until permissions.length)
                        .mapNotNull { permissions.item(it) as? Element }
                        .any { it.getAttribute("android:name") == "android.permission.MANAGE_EXTERNAL_STORAGE" }
                    if (!hasManageAllFiles) {
                        val permission = document.createElement("uses-permission").apply {
                            setAttribute("android:name", "android.permission.MANAGE_EXTERNAL_STORAGE")
                        }
                        val application = document.getElementsByTagName("application").item(0)
                        if (application != null) manifestNode.insertBefore(permission, application)
                        else manifestNode.appendChild(permission)
                    }
                }
            }
        },
    )

    execute {
        val bypass200MbLimit = bypass200MbLimitOption.value != false
        val customScanRoots = customScanRootsOption.value.orEmpty().trim()

        // 0. Configure Patch Options in extension MediaScannerConfig
        if (!bypass200MbLimit) {
            val configClass = classDefByOrNull { it.type == CONFIG_CLASS }
            mutableClassDefBy(configClass!!).methods
                .firstOrNull { it.name == "isBypass200MbLimitDefault" && it.returnType == "Z" }
                ?.addInstructions(
                    0,
                    """
                        const/4 v0, 0x0
                        return v0
                    """.trimIndent(),
                )
        }

        if (customScanRoots.isNotEmpty()) {
            val escaped = customScanRoots
                .replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", "\\n")
                .replace("\r", "")
            val configClass = classDefByOrNull { it.type == CONFIG_CLASS }
            mutableClassDefBy(configClass!!).methods
                .firstOrNull { it.name == "getPatchConfiguredRoots" && it.returnType == "Ljava/lang/String;" }
                ?.addInstructions(
                    0,
                    """
                        const-string v0, "$escaped"
                        return-object v0
                    """.trimIndent(),
                )
        }

        // 1. Hook ContentResolverWrapper.<init>(Context)V to initialize MediaStoreBridge cleanly.
        contentResolverWrapperInitFingerprint().method.addInstruction(
            0,
            "invoke-static/range { p1 .. p1 }, $BRIDGE_CLASS->init(Landroid/content/Context;)V",
        )

        // 2. Hook HomeActivity.onStart()V (with fallback to onResume()V) for debounced background scans.
        // Using onStart() avoids any index-0 overlap with GmsCoreSupportPatch on HomeActivity.onCreate(Bundle).
        val activityLifecycleResult = runCatching { googlePhotosHomeActivityOnStartFingerprint().method }
            .recoverCatching { googlePhotosHomeActivityOnResumeFingerprint().method }
        activityLifecycleResult.onSuccess { lifecycleMethod ->
            lifecycleMethod.addInstruction(
                0,
                "invoke-static/range { p0 .. p0 }, $BRIDGE_CLASS->onActivityStarted(Landroid/app/Activity;)V",
            )
        }.onFailure { err ->
            PATCH_LOGGER.warning("Optional HomeActivity lifecycle hook skipped: ${err.message}")
        }

        // 3. Gracefully hook the local-media read permission check resolved from ContentResolverWrapper.o(Uri)Z
        // so SAF-authorized directories work when legacy storage permission is absent.
        runCatching {
            val readPermGuardMethod = contentResolverWrapperReadPermissionFingerprint().method
            val permHelperRef = readPermGuardMethod.implementation?.instructions
                ?.mapNotNull { (it as? ReferenceInstruction)?.reference as? MethodReference }
                ?.firstOrNull { ref ->
                    ref.returnType == "Z" && ref.parameterTypes.toList() == listOf("Landroid/content/Context;")
                }
                ?: throw PatchException("Could not resolve local media permission helper from read-permission guard")

            val permHelperClass = classDefBy { it.type == permHelperRef.definingClass }
            val mutablePermHelperMethod = mutableClassDefBy(permHelperClass).methods.firstOrNull {
                it.name == permHelperRef.name &&
                    it.returnType == "Z" &&
                    it.parameterTypes.toList() == listOf("Landroid/content/Context;")
            } ?: throw PatchException(
                "Could not find mutable permission helper method ${permHelperRef.definingClass}->${permHelperRef.name}",
            )

            val returnIndices = mutablePermHelperMethod.implementation?.instructions
                ?.mapIndexedNotNull { idx, insn ->
                    if (insn.opcode == Opcode.RETURN) idx to (insn as OneRegisterInstruction).registerA else null
                }
                ?.asReversed()
                .orEmpty()

            if (returnIndices.isEmpty()) {
                throw PatchException("Permission helper method has no RETURN instruction")
            }

            for ((returnIndex, resultReg) in returnIndices) {
                mutablePermHelperMethod.addInstructions(
                    returnIndex,
                    """
                        invoke-static/range { v$resultReg .. v$resultReg }, $BRIDGE_CLASS->checkMediaReadPermission(Z)Z
                        move-result v$resultReg
                    """.trimIndent(),
                )
            }

            // Initialize appContext at method entry where p0 is guaranteed to hold android.content.Context
            mutablePermHelperMethod.addInstruction(
                0,
                "invoke-static/range { p0 .. p0 }, $BRIDGE_CLASS->init(Landroid/content/Context;)V",
            )
        }.onFailure { err ->
            PATCH_LOGGER.warning("Optional read-permission helper hook skipped: ${err.message}")
        }

        // 4. Redirect ContentResolver media query, stream, descriptor, and MIME type invocations
        // across all Google Photos DEX classes (excluding our own extension package) to MediaStoreBridge.
        var redirectedCallSites = 0
        classDefForEach { classDef ->
            if (classDef.type.startsWith(EXTENSION_PACKAGE_PREFIX)) return@classDefForEach
            if (classDef.methods.none { it.hasInterceptedContentResolverCall() }) return@classDefForEach

            mutableClassDefBy(classDef).methods.forEach { method ->
                val instructions = method.implementation?.instructions?.toList() ?: return@forEach
                instructions.forEachIndexed { index, instruction ->
                    if (instruction.opcode != Opcode.INVOKE_VIRTUAL &&
                        instruction.opcode != Opcode.INVOKE_VIRTUAL_RANGE
                    ) {
                        return@forEachIndexed
                    }
                    val methodRef = (instruction as? ReferenceInstruction)?.reference as? MethodReference
                        ?: return@forEachIndexed
                    if (!methodRef.isInterceptedContentResolverMethod()) {
                        return@forEachIndexed
                    }

                    val bridgeRef = "$BRIDGE_CLASS->${methodRef.name}(" +
                        (listOf(CONTENT_RESOLVER_CLASS) + methodRef.parameterTypes.map { it.toString() }).joinToString("") +
                        ")${methodRef.returnType}"

                    when (instruction) {
                        is Instruction35c -> {
                            val registers = listOf(
                                instruction.registerC,
                                instruction.registerD,
                                instruction.registerE,
                                instruction.registerF,
                                instruction.registerG,
                            ).take(instruction.registerCount).joinToString(", ") { "v$it" }
                            method.replaceInstruction(index, "invoke-static {$registers}, $bridgeRef")
                            redirectedCallSites++
                        }
                        is Instruction3rc -> {
                            val first = instruction.startRegister
                            val last = first + instruction.registerCount - 1
                            method.replaceInstruction(index, "invoke-static/range { v$first .. v$last }, $bridgeRef")
                            redirectedCallSites++
                        }
                    }
                }
            }
        }

        if (redirectedCallSites == 0) {
            throw PatchException("No ContentResolver media call sites were found to redirect")
        }

        // 5. Optional 200MB (209715200L) backup file size limit bypass with graceful server-flag fallback.
        if (bypass200MbLimit) {
            var bypassedMethods = 0
            var bypassedInstructions = 0
            classDefForEach { classDef ->
                if (!isEligible200MbSizeLimitClass(classDef.type)) return@classDefForEach
                if (classDef.methods.none { find200MbWideLiteralIndices(it).isNotEmpty() }) {
                    return@classDefForEach
                }

                mutableClassDefBy(classDef).methods.forEach { method ->
                    val replaced = apply200MbBypassToMutableMethod(method)
                    if (replaced > 0) {
                        bypassedMethods++
                        bypassedInstructions += replaced
                    }
                }
            }
            if (bypassedInstructions == 0) {
                PATCH_LOGGER.info(
                    "No hardcoded 209715200L (200 MiB) size-threshold constants found in target DEX; " +
                        "skipping bytecode size-bypass hook gracefully (runtime scanner limit bypass remains active).",
                )
            } else {
                PATCH_LOGGER.info(
                    "Bypassed $bypassedInstructions 200 MiB size-limit constant(s) across $bypassedMethods method(s).",
                )
            }
        }
    }
}

private fun Method.hasInterceptedContentResolverCall(): Boolean =
    implementation?.instructions?.any { instruction ->
        if (instruction.opcode != Opcode.INVOKE_VIRTUAL &&
            instruction.opcode != Opcode.INVOKE_VIRTUAL_RANGE
        ) {
            return@any false
        }
        val ref = (instruction as? ReferenceInstruction)?.reference as? MethodReference ?: return@any false
        ref.isInterceptedContentResolverMethod()
    } == true

private fun MethodReference.isInterceptedContentResolverMethod(): Boolean {
    if (definingClass != CONTENT_RESOLVER_CLASS) return false
    val sig = "${name}(${parameterTypes.joinToString("")})${returnType}"
    return sig in INTERCEPTED_RESOLVER_SIGNATURES
}
