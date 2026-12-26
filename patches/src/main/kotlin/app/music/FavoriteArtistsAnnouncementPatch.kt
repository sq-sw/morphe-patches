package app.music

import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.PatchException
import app.shared.fieldReferenceOrNull
import app.shared.methodReferenceOrNull
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.Opcode

val hideFavoriteArtistsAnnouncementPatch = patch(
    name = "Hide Favorite Artists announcement",
    description = "Hides the bottom sheet announcing the monthly top artists feature.",
    default = true,
) {
    targetMusic()
    execute {
        val kind = if (isDecember) "Lmk30;" else "Lsdw;"
        val filter = if (isDecember) "Lok30;" else "Ludw;"
        val method = mutableClassDefBy(if (isDecember) "Ly20;" else "Lbz5;").methods.singleOrNull { it.name == "invokeSuspend" }
            ?: throw PatchException("Favorite Artists announcement coroutine was not found")
        val instructions = method.implementation!!.instructions
        val gateIndex = instructions.indices.singleOrNull { index ->
            instructions[index].fieldReferenceOrNull()?.toString() == "$kind->g:$kind" &&
                instructions.getOrNull(index + 1)?.methodReferenceOrNull()?.toString() == "$filter->a($kind)Z" &&
                instructions.getOrNull(index + 2)?.opcode == Opcode.MOVE_RESULT &&
                instructions.getOrNull(index + 3)?.opcode == Opcode.IF_EQZ
        } ?: throw PatchException("Favorite Artists announcement gate was not found")

        // Follow the existing disabled branch before querying the announcement or emitting it.
        val result = instructions[gateIndex + 2] as OneRegisterInstruction
        method.replaceInstruction(gateIndex + 2, "const/16 v${result.registerA}, 0x0")
    }
}
