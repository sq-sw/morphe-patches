package app.shared

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.mutableClassDefBy
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction

internal fun disableConfigFlags(owner: String, flags: Set<String>, expected: Int = 2) {
    val builder = owner.dropLast(1) + "\$Builder;"
    val constructors = mutableClassDefBy(owner).methods.filter {
        it.name == "<init>" && it.parameterTypes.singleOrNull()?.toString() in setOf(owner, builder)
    }
    if (constructors.size != expected) throw PatchException("Expected $expected config constructors for $owner")
    for (constructor in constructors) {
        val code = constructor.implementation!!.instructions
        // Initialize final fields in the constructor, before any SDK code can read them.
        for (flag in flags) {
            val write = code.indices.singleOrNull { i ->
                code[i].opcode == Opcode.IPUT_OBJECT &&
                    code[i].fieldReferenceOrNull()?.toString() == "$owner->$flag:Ljava/lang/Boolean;"
            } ?: throw PatchException("Missing config flag $owner->$flag")
            val reg = (code[write] as TwoRegisterInstruction).registerA
            constructor.addInstructions(write, "sget-object v$reg, Ljava/lang/Boolean;->FALSE:Ljava/lang/Boolean;")
        }
    }
}
