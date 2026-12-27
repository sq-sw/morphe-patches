package app.music

import app.shared.requireMethod

import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.PatchException
import app.shared.fieldReferenceOrNull
import app.shared.methodReferenceOrNull
import app.shared.stringReferenceOrNull
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.Opcode

val hideCookieScreenPatch = patch(
    name = "Hide cookie consent screen",
    description = "Skips the Music welcome screen without accepting or declining cookies. Does not block cookies or change saved consent.",
    default = true,
) {
    targetMusic()
    execute {
        val kind = if (isDecember) "Lmk30;" else "Lsdw;"
        val filter = if (isDecember) "Lok30;" else "Ludw;"
        val field = "$kind->c:$kind"
        val init = requireMethod(kind, "<clinit>", "V").implementation!!.instructions
        val label = init.indexOfFirst { it.stringReferenceOrNull() == "GDPR" }
        if (label < 0 || init.getOrNull(label + 3)?.fieldReferenceOrNull()?.toString() != field)
            throw PatchException("Unknown GDPR screen identifier")

        val create = requireMethod("Lru/yandex/music/main/MainScreenActivity;", "onCreate", "V", "Landroid/os/Bundle;")
        val code = create.implementation!!.instructions
        val index = code.indices.singleOrNull { code[it].fieldReferenceOrNull()?.toString() == field }
            ?: throw PatchException("Missing GDPR screen check")
        val branch = index + if (isDecember) 3 else 4
        if (code[index + 1].methodReferenceOrNull()?.toString() != "$filter->a($kind)Z" ||
            code[index + 2].opcode != Opcode.MOVE_RESULT ||
            code[branch].opcode != Opcode.IF_NEZ ||
            (code[branch] as OneRegisterInstruction).registerA != (code[index + 2] as OneRegisterInstruction).registerA ||
            code[branch + 1].opcode != Opcode.MOVE || code[branch + 2].opcode != Opcode.GOTO ||
            code.none { it.opcode == Opcode.CONST_CLASS &&
                (it as ReferenceInstruction).reference.toString() == "Lru/yandex/music/gdpr/GdprScreenActivity;" })
            throw PatchException("Unexpected GDPR startup branch")

        // Fall through to the existing disabled path before the blocking storage read.
        // Never invoke the OK handler, write gdpr_accepted or submit feedback.
        create.replaceInstruction(branch, "nop")
    }
}
