package app.music

import app.shared.requireMethod

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.document
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.PatchException
import app.shared.childrenNamed
import app.shared.methodReferenceOrNull
import app.shared.removeChildren
import app.shared.stringReferenceOrNull
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.Opcode

private const val capturePermission = "android.permission.DETECT_SCREEN_CAPTURE"
private const val screenshotSdk = "Lio/appmetrica/analytics/screenshot/"

private val removeCapturePermission = patch {
    execute {
        document("AndroidManifest.xml").use { document ->
            val root = document.documentElement
            root.removeChildren(root.childrenNamed("uses-permission", "uses-permission-sdk-23")
                .filter { it.getAttribute("android:name") == capturePermission })
        }
    }
}

val disableScreenshotDetection = patch(
    name = "Disable screenshot detection",
    description = "Stops Music, stories, web chat and AppMetrica from listening for screenshots. Keeps manual sharing available.",
    default = true,
) {
    targetMusic()
    dependsOn(removeCapturePermission)
    execute {
        val activity = "Landroid/app/Activity;"
        val callback = "Landroid/app/Activity\$ScreenCaptureCallback;"
        val register = "${activity}->registerScreenCaptureCallback(Ljava/util/concurrent/Executor;$callback)V"
        val unregister = "${activity}->unregisterScreenCaptureCallback($callback)V"
        val owners = if (isDecember) listOf("Lnps;", "Lfb;", "Lp730;", "Lh2z;")
            else listOf("Ly5o;", "Lpb;", "Ly3w;", "Lids;")
        val calls = mutableMapOf(register to 0, unregister to 0)
        // Remove paired Android calls, preserving the rest of each lifecycle method.
        for (owner in owners + "${screenshotSdk}impl/c;") {
            for (method in mutableClassDefBy(owner).methods) {
                val code = method.implementation?.instructions ?: continue
                for (i in code.indices) {
                    if (code[i].opcode != Opcode.INVOKE_VIRTUAL) continue
                    val target = code[i].methodReferenceOrNull()?.toString() ?: continue
                    val count = calls[target] ?: continue
                    method.replaceInstruction(i, "nop")
                    calls[target] = count + 1
                }
            }
        }
        if (calls.values.any { it != 4 }) throw PatchException("Unexpected screen capture callbacks: $calls")

        // Skip the story effect via its pre-Android 14 path, including the permission assertion.
        val bridge = requireMethod(if (isDecember) "Ldc80;" else "Ldg00;", "invoke",
            "Ljava/lang/Object;", "Ljava/lang/Object;", "Ljava/lang/Object;")
        val code = bridge.implementation!!.instructions
        val permission = code.indexOfFirst { it.stringReferenceOrNull() == capturePermission }
        if (permission < 8 || code[permission - 6].opcode != Opcode.IF_GE ||
            code[permission - 5].opcode != Opcode.GOTO ||
            (code[permission - 7] as? NarrowLiteralInstruction)?.narrowLiteral != 34 ||
            code[permission + 1].methodReferenceOrNull()?.name != "checkSelfPermission") {
            throw PatchException("Missing story screenshot effect")
        }
        bridge.replaceInstruction(permission - 6, "nop")

        // Older devices use service polling and a MediaStore observer. Do not start
        // any captor or re-enable one on a remote configuration update.
        requireMethod("${screenshotSdk}internal/ScreenshotClientModuleEntryPoint;", "onActivated", "V")
            .addInstructions(0, "return-void")
        requireMethod("${screenshotSdk}impl/V;", "a", "V", "${screenshotSdk}impl/l;")
            .addInstructions(0, "return-void")
    }
}
