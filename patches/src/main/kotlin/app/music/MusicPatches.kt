package app.music

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.smali.ExternalLabel
import app.shared.fieldReferenceOrNull
import app.shared.methodReferenceOrNull
import app.shared.stringReferenceOrNull
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction

internal fun BytecodePatchContext.requireMethod(
    owner: String,
    name: String,
    returnType: String,
    vararg parameters: String,
): MutableMethod = mutableClassDefBy(owner).methods.singleOrNull {
    it.name == name && it.returnType == returnType && it.parameterTypes.map(CharSequence::toString) == parameters.toList()
} ?: throw PatchException("Missing method: $owner->$name")

val disableLaunchPromotionPatch = bytecodePatch(
    name = "Remove launch promotion",
    description = "Skips the server-driven full-screen splash promotion shown when opening Yandex Music.",
    default = true,
) {
    compatibleWith(MUSIC_COMPATIBILITY)
    execute {
        // This is the optional dynamic splash controller. Its existing disabled branch returns normally.
        val controller = requireMethod(if (isDecember) "Lmv10;" else "Ldyu;", "b", "V")
        val attach = if (isDecember) "Lwbq;->g(Llv10;)V" else "Lehm;->f(Lcyu;)V"
        val instructions = controller.implementation!!.instructions
        if (instructions.none { it.methodReferenceOrNull()?.toString() == attach }) {
            throw PatchException("Dynamic splash attachment was not found")
        }
        controller.addInstructions(0, "return-void")
    }
}

val hideConcertsTabPatch = bytecodePatch(
    name = "Hide Concerts tab",
    description = "Removes Concerts from both layouts of the bottom navigation.",
    default = true,
) {
    compatibleWith(MUSIC_COMPATIBILITY)
    execute {
        val tabClass = if (isDecember) "Lcom/yandex/music/design/components/bottomtabs/MusicBottomTabsView;" else "Lzvk;"
        val concert = if (isDecember) "Lpo4;->i:Lpo4;" else "La74;->i:La74;"
        val feature = if (isDecember) "Lza8;" else "Lja7;"
        val enabled = if (isDecember) "Le8a;->e()Z" else "Liy8;->a()Z"
        val tabs = requireMethod(tabClass, "x", "V")
        val feed = requireMethod(if (isDecember) "Ljkl;" else "Lp3k;", "emit", "Ljava/lang/Object;", "Ljava/lang/Object;", "Lkotlin/coroutines/Continuation;")
        for ((method, expectedCount) in listOf(tabs to 1, feed to 2)) {
            val instructions = method.implementation!!.instructions
            val concertGates = instructions.indices.filter { index ->
                instructions[index].fieldReferenceOrNull()?.toString() == concert &&
                    index >= 4 &&
                    instructions[index - 1].opcode == Opcode.IF_EQZ &&
                    instructions[index - 2].opcode == Opcode.MOVE_RESULT &&
                    instructions[index - 3].methodReferenceOrNull()?.toString() == enabled &&
                    (instructions[index - 4] as? ReferenceInstruction)?.reference?.toString() == feature
            }
            if (concertGates.size != expectedCount) {
                throw PatchException("Expected $expectedCount Concerts feature checks in ${method.definingClass}, found ${concertGates.size}")
            }
            for (index in concertGates) {
                val register = (instructions[index - 2] as OneRegisterInstruction).registerA
                method.replaceInstruction(index - 2, "const/16 v$register, 0x0")
            }
        }
    }
}

val disablePlaybackResumptionPatch = bytecodePatch(
    name = "Disable media card restoration",
    description = "Disables Media3 playback resumption and removes the media notification after playback pauses and the foreground grace period ends.",
    default = true,
) {
    compatibleWith(MUSIC_COMPATIBILITY)
    execute {
        val session = if (isDecember) "Ltwm;" else "Ljzj;"
        val callback = if (isDecember) requireMethod("Lqwm;", "f", "Lu1l;", session, "Lu0n;")
            else requireMethod("Ldbr;", "c", "Lzdi;", session, "Lhzj;")
        val instructions = callback.implementation!!.instructions
        // December inlines the failed future. Use the existing disabled path in both builds.
        val log = instructions.indexOfFirst { it.stringReferenceOrNull() == "onPlaybackResumption(" }
        val gate = (0 until log).singleOrNull { i ->
            instructions[i].methodReferenceOrNull()?.toString() == "Ljava/lang/Boolean;->booleanValue()Z" &&
                instructions[i + 1].opcode == Opcode.MOVE_RESULT && instructions[i + 2].opcode == Opcode.IF_NEZ &&
                instructions[i + 3].opcode == (if (isDecember) Opcode.NEW_INSTANCE else Opcode.INVOKE_SUPER) &&
                (instructions[i + 3] as ReferenceInstruction).reference.toString() ==
                    (if (isDecember) "Ljava/lang/UnsupportedOperationException;" else "Lezj;->c(Ljzj;Lhzj;)Lzdi;")
        } ?: throw PatchException("Media3 disabled resumption path was not found")
        val result = (instructions[gate + 1] as OneRegisterInstruction).registerA
        callback.replaceInstruction(gate + 1, "const/16 v$result, 0x0")

        val managerType = "Landroidx/media3/session/MediaNotificationManager;"
        val player = if (isDecember) "Latm;" else "Lxqj;"
        val playWhenReady = if (isDecember) "f0" else "g0"
        val update = requireMethod(managerType, "h", "V", session, "Z")
        val updateInstructions = update.implementation!!.instructions
        val shouldShow = updateInstructions.indexOfFirst {
            it.methodReferenceOrNull()?.toString() == "$managerType->g($session)Z"
        }
        val cancel = shouldShow + 3
        if (shouldShow < 0 || updateInstructions.getOrNull(shouldShow + 2)?.opcode != Opcode.IF_NEZ ||
            updateInstructions.getOrNull(cancel)?.opcode != Opcode.MOVE_OBJECT ||
            updateInstructions.getOrNull(cancel + 1)?.opcode != Opcode.GOTO ||
            updateInstructions.none { it.methodReferenceOrNull()?.toString() ==
                "Landroid/app/NotificationManager;->cancel(Ljava/lang/String;I)V" }) {
            throw PatchException("Media3 notification cancellation branch was not found")
        }
        // Reuse Media3's cancellation path on pause once foreground mode is no longer required.
        // While foreground mode is required, the service must keep its notification.
        update.addInstructionsWithLabels(
            shouldShow,
            """
                if-nez p2, :show
                invoke-virtual {p0, p1}, $managerType->b($session)$player
                move-result-object v1
                if-eqz v1, :cancel
                invoke-virtual {v1}, $player->${playWhenReady}()Z
                move-result v1
                if-eqz v1, :cancel
                :show
                nop
            """.trimIndent(),
            ExternalLabel("cancel", updateInstructions[cancel]),
        )
    }
}
