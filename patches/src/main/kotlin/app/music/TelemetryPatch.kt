package app.music

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import app.shared.fieldReferenceOrNull
import app.shared.methodReferenceOrNull
import app.shared.stringReferenceOrNull
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction

val disableMusicTelemetryPatch = bytecodePatch(
    name = "Disable Music telemetry and Crashlytics uploads",
    description = "Skips technical metric exports and keeps Firebase Crashlytics automatic collection off.",
    default = true,
) {
    compatibleWith(MUSIC_COMPATIBILITY)
    execute {
        val exporter = if (isDecember) "Lcpj;" else "Lb4h;"
        val result = if (isDecember) "Lio/opentelemetry/sdk/common/CompletableResultCode;" else "Loq6;"
        val send = requireMethod(exporter, if (isDecember) "q" else "c", result, "Ljava/lang/String;")
        val export = requireMethod(exporter, if (isDecember) "export" else "b", result, "Ljava/util/Collection;")
        val code = export.implementation!!.instructions
        val empty = code.indices.singleOrNull { i ->
            code[i].methodReferenceOrNull()?.toString() == "Ljava/util/Collection;->isEmpty()Z" &&
                code[i + 1].opcode == Opcode.MOVE_RESULT && code[i + 2].opcode == Opcode.IF_EQZ
        } ?: throw PatchException("Missing empty metric batch path")
        if (send.implementation!!.instructions.none {
                it.stringReferenceOrNull() == "https://telemetry.music.yandex.net/telemetry/android"
            } || code.none { it.methodReferenceOrNull()?.toString() == "$exporter->${send.name}(Ljava/lang/String;)$result" }) {
            throw PatchException("Unexpected Music metric exporter")
        }
        // Reuse the empty batch path before JSON serialization and HTTP.
        val register = (code[empty + 1] as OneRegisterInstruction).registerA
        export.replaceInstruction(empty + 1, "const/16 v$register, 0x1")

        // R8 inlined the public Firebase setters. A persisted override can outrank the
        // manifest flag, and Music actively sets it back to true when it sees false.
        val owner = if (isDecember) "Lqo9;" else "Lmj8;"
        val enabled = requireMethod(owner, if (isDecember) "l" else "c", "Z")
        val init = requireMethod(owner, "<init>", "V", if (isDecember) "Lp1g;" else "Lb4e;")
        val constructor = init.implementation!!.instructions
        if (constructor.none { it.stringReferenceOrNull() == "firebase_crashlytics_collection_enabled" } ||
            constructor.none { it.methodReferenceOrNull()?.toString() == "$owner->${enabled.name}()Z" }) {
            throw PatchException("Missing Crashlytics collection decision")
        }
        val restore = requireMethod(
            if (isDecember) "Ly49;" else "Lyy7;", "invokeSuspend", "Ljava/lang/Object;", "Ljava/lang/Object;",
        )
        val body = restore.implementation!!.instructions
        val warning = body.indexOfFirst {
            it.stringReferenceOrNull() == "unexpected crashlytics collection state: expected enabled, was disabled"
        }
        if (warning < 5 || body[warning - 2].opcode != Opcode.IF_EQZ ||
            body[warning - 3].opcode != Opcode.MOVE_RESULT ||
            body[warning - 4].methodReferenceOrNull()?.definingClass != "Lkotlin/jvm/internal/Intrinsics;" ||
            body.none { it.methodReferenceOrNull()?.toString() == "$owner->${enabled.name}()Z" }) {
            throw PatchException("Unexpected Crashlytics restore check")
        }
        val comparison = (body[warning - 3] as OneRegisterInstruction).registerA
        restore.replaceInstruction(warning - 3, "const/16 v$comparison, 0x0")
        enabled.addInstructions(0, "const/4 v0, 0x0\nreturn v0")
    }
}

val disableVideoTrackingPatch = bytecodePatch(
    name = "Disable video watch tracking",
    description = "Skips the OTT video event tracker, including start, progress and heartbeat reports.",
    default = true,
) {
    compatibleWith(MUSIC_COMPATIBILITY)
    execute {
        val video = "Lru/yandex/video/m3/ott/data/dto/VhVideoData;"
        val gate = requireMethod(video, "getShouldUseOttTracking", "Z")
        val code = gate.implementation!!.instructions
        if (code.size != 2 || code.first().fieldReferenceOrNull()?.toString() != "$video->shouldUseOttTracking:Z" ||
            code.last().opcode != Opcode.RETURN) {
            throw PatchException("Unexpected OTT tracking flag")
        }
        // Avoid creating the tracker and its queue. Leave the playback position getter alone.
        gate.addInstructions(0, "const/4 v0, 0x0\nreturn v0")
    }
}
