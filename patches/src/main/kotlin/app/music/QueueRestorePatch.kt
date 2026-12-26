package app.music

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import app.shared.methodReferenceOrNull
import app.shared.stringReferenceOrNull
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction

val limitQueueRestoreDelayPatch = bytecodePatch(
    name = "Limit queue restore delay",
    description = "Waits at most 750 ms for cross-device sync before trying the saved local queue. Affects My Wave and the mini-player.",
    default = true,
) {
    compatibleWith(MUSIC_COMPATIBILITY)
    execute {
        val december = isDecember
        val config = if (december) "Lv7x;" else "Lapq;"
        val timeout = requireMethod(config, "b", "J")
        if (timeout.implementation!!.instructions.none { it.stringReferenceOrNull() == "restoreYnisonTimeout" }) {
            throw PatchException("Missing Ynison restore timeout")
        }
        // Only shorten the scheduled local fallback. Keep the strategy, sync listener,
        // cancellation on successful sync, and disabled/shorter timeouts intact.
        val job = requireMethod(if (december) "Lv7j;" else "Lyyo;", if (december) "t" else "invokeSuspend",
            "Ljava/lang/Object;", "Ljava/lang/Object;")
        val code = job.implementation!!.instructions
        val read = code.indices.singleOrNull { code[it].methodReferenceOrNull()?.toString() == "$config->b()J" }
            ?: throw PatchException("Missing queue fallback job")
        val delay = if (december) "Lk59;->Q" else "Lao0;->t"
        val restore = if (december) "Ld8x;->b(Ljava/lang/String;Lsr8;)" else "Lipq;->c(Ljava/lang/String;Lin7;)"
        val lo = if (december) 7 else 4
        val call = code.getOrNull(read + 4) as? FiveRegisterInstruction
        if (code[read + 1].opcode != Opcode.MOVE_RESULT_WIDE ||
            (code[read + 1] as OneRegisterInstruction).registerA != lo ||
            call?.registerC != lo || call.registerD != lo + 1 ||
            call.methodReferenceOrNull()?.toString() != "$delay(JLkotlin/coroutines/Continuation;)Ljava/lang/Object;" ||
            code.getOrNull(read + 12)?.methodReferenceOrNull()?.toString() != "${restore}Ljava/lang/Object;") {
            throw PatchException("Unexpected queue restore coroutine")
        }
        // The state label has been saved. December still needs v6 = null after delay.
        val tmp = if (december) 5 else 8
        job.addInstructions(read + 4, """
            const-wide/16 v$tmp, 0x2ee
            invoke-static {v$lo, v${lo + 1}, v$tmp, v${tmp + 1}}, Ljava/lang/Math;->min(JJ)J
            move-result-wide v$lo
            ${if (december) "const/4 v6, 0x0" else ""}
        """.trimIndent())
    }
}
