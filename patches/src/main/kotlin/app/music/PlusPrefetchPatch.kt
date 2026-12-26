package app.music

import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import app.shared.fieldReferenceOrNull
import app.shared.methodReferenceOrNull
import app.shared.stringReferenceOrNull
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction

val plusPrefetchPatch = bytecodePatch(
    name = "Prefetch Plus menu resources",
    description = "Enables the Plus SDK's resource cache. Uses extra data and storage. WebView falls back to normal loading for unfinished files.",
    default = false,
) {
    compatibleWith(MUSIC_COMPATIBILITY)
    execute {
        val december = isDecember
        val owner = if (december) "Lmzv;" else "Lcom/yandex/plus/home/api/prefetch/k;"
        val flag = if (december) "Ll3v;->l:Lpqf;"
            else "Lcom/yandex/plus/home/featureflags/f;->l:Lcom/yandex/plus/core/featureflags/i;"
        val start = requireMethod(owner, if (december) "g" else "h", "V")
        val lookup = requireMethod(owner, if (december) "f" else "g", "Ljava/lang/Object;",
            "Ljava/lang/String;", if (december) "Lsr8;" else "Lin7;")
        for ((method, marker) in listOf(start to "loadPrefetch() prefetchEnabled = ",
            lookup to "Url found in prefetch.txt url = ")) {
            val code = method.implementation!!.instructions
            val index = code.indices.singleOrNull { code[it].fieldReferenceOrNull()?.toString() == flag }
                ?: throw PatchException("Missing Plus prefetch flag")
            if (code.none { it.stringReferenceOrNull() == marker } ||
                code[index + 1].methodReferenceOrNull()?.returnType != "Z" ||
                code[index + 2].opcode != Opcode.MOVE_RESULT) {
                throw PatchException("Unexpected Plus cache method")
            }
            val result = (code[index + 2] as OneRegisterInstruction).registerA
            method.replaceInstruction(index + 2, "const/16 v$result, 0x1")
        }

        // The SDK map also contains in-flight jobs. Only use completed files here,
        // leaving background downloads and WebView's normal miss handling intact.
        val code = lookup.implementation!!.instructions
        val keys = code.indexOfFirst {
            it.methodReferenceOrNull()?.toString() == "Ljava/util/Map;->keySet()Ljava/util/Set;"
        }
        if (keys < 1 || code[keys + 1].opcode != Opcode.MOVE_RESULT_OBJECT ||
            code[keys + 2].methodReferenceOrNull()?.toString() != "Ljava/util/Set;->contains(Ljava/lang/Object;)Z" ||
            code[keys + 3].opcode != Opcode.MOVE_RESULT || code[keys + 4].opcode != Opcode.IF_NEZ) {
            throw PatchException("Missing Plus cache lookup")
        }
        val map = (code[keys] as FiveRegisterInstruction).registerC
        val entry = (code[keys + 1] as OneRegisterInstruction).registerA
        val key = (code[keys + 2] as FiveRegisterInstruction).registerD
        val hit = (code[keys + 3] as OneRegisterInstruction).registerA
        val saved = if (december) "Lezv;" else "Lcom/yandex/plus/home/api/prefetch/c;"
        lookup.replaceInstruction(keys, "invoke-interface {v$map, v$key}, Ljava/util/Map;->get(Ljava/lang/Object;)Ljava/lang/Object;")
        lookup.replaceInstruction(keys + 2, "instance-of v$hit, v$entry, $saved")
        lookup.replaceInstruction(keys + 3, "nop")
    }
}
