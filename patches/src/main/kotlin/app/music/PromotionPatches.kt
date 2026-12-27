package app.music

import app.shared.requireMethod
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.smali.ExternalLabel
import app.shared.fieldReferenceOrNull
import app.shared.methodReferenceOrNull
import app.shared.stringReferenceOrNull
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.Opcode

val hideFeedAdsPatch = patch(
    name = "Hide ads in What to listen to",
    description = "Removes promotional banner blocks and skips Special and Featured cards carrying an ad disclaimer.",
    default = true,
) {
    targetMusic()

    execute {
        val registrar = if (isDecember) "Lcik;" else "Lmvh;"
        val registry = requireMethod(if (isDecember) "Lpp6;" else "Lro;", "invoke", "Ljava/lang/Object;", "Ljava/lang/Object;", "Ljava/lang/Object;")
        val instructions = registry.implementation!!.instructions
        val bannerTypes = listOf("BANNER", "DYNAMIC_BANNER")
        bannerTypes.forEach { type ->
            val typeIndex = instructions.indices.singleOrNull { instructions[it].stringReferenceOrNull() == type }
                ?: throw PatchException("Feed block registration for $type was not found")
            val registration = (typeIndex + 1..typeIndex + 7).firstOrNull {
                instructions.getOrNull(it)?.methodReferenceOrNull()?.toString() ==
                    "$registrar->a([Ljava/lang/String;Lkotlin/jvm/functions/Function0;)V"
            } ?: throw PatchException("Feed block registry call for $type was not found")
            registry.replaceInstruction(registration, "nop")
        }

        // A null Special DTO maps to an error and a permanent skeleton. Allow the
        // success state, then omit only the ad content before opening its Compose group.
        val special = if (isDecember) "Lrs10;" else "Lsvu;"
        val render = if (isDecember) requireMethod("Lckv;", "m", "V", special, "Lms10;", "Ls1o;", "Lio7;", "I")
            else requireMethod("Lqsn;", "p", "V", special, "Lnvu;", "Lypk;", "Llv6;", "I")
        val code = render.implementation!!.instructions
        val field = "$special->l:Ljava/lang/String;"
        val model = requireMethod(special, "toString", "Ljava/lang/String;").implementation!!.instructions
        val label = model.indexOfFirst { it.stringReferenceOrNull() == ", advDisclaimer=" }
        if (label < 0 || model.getOrNull(label + 2)?.fieldReferenceOrNull()?.toString() != field ||
            code[0].opcode != Opcode.MOVE_OBJECT_FROM16 || (code[0] as TwoRegisterInstruction).registerA != 1) {
            throw PatchException("Unexpected Special block UI data")
        }
        render.addInstructionsWithLabels(1, """
            iget-object v0, v1, $field
            if-eqz v0, :original
            invoke-virtual {v0}, Ljava/lang/String;->isEmpty()Z
            move-result v0
            if-nez v0, :original
            return-void
        """.trimIndent(), ExternalLabel("original", code[1]))

        // Featured is a list. Filter individual items before the pager computes its size.
        val owner = if (isDecember) "Lesf;" else "Lyvd;"
        val mapper = requireMethod(owner, "a", if (isDecember) "Ltrf;" else "Lovd;", "Landroid/content/Context;")
        val original = mapper.implementation!!.instructions
        val disclaimer = "$owner->g:Ljava/lang/String;"
        if (original.none { it.fieldReferenceOrNull()?.toString() == disclaimer }) {
            throw PatchException("Featured ad disclaimer was not found")
        }
        mapper.addInstructionsWithLabels(0, """
            iget-object v0, p0, $disclaimer
            if-eqz v0, :original
            invoke-virtual {v0}, Ljava/lang/String;->isEmpty()Z
            move-result v0
            if-nez v0, :original
            const/4 v0, 0x0
            return-object v0
        """.trimIndent(), ExternalLabel("original", original[0]))
    }
}

val hidePromotionalPopupsPatch = patch(
    name = "Hide promotional pop-ups",
    description = "Skips feature announcements and automatic messages at launch, on music tabs and in the full-screen player.",
    default = true,
) {
    targetMusic()

    execute {
        val kind = if (isDecember) "Lmk30;" else "Lsdw;"
        val filter = if (isDecember) "Lok30;" else "Ludw;"
        val onboarding = requireMethod(filter, "a", "Z", kind)
        val onboardingInstructions = onboarding.implementation!!.instructions
        if (onboardingInstructions.first().fieldReferenceOrNull()?.toString() != "$filter->a:[$kind") {
            throw PatchException("One-time announcement filter was not found")
        }
        val announcements = listOf(
            "UPSALE",
            "WHATS_NEW",
            "LANDING_WAVE_ONBOARDING_POPUP",
            "EXPANDED_PLAYER_TIMER_ONBOARDING",
            "ARTIST_SCREEN_ARTIST_PICK_POPUP",
            "CONCERT_TAB_ONBOARDING",
        )
        // Resolve names once when patching. Favorite Artists and GDPR have independent switches.
        val init = requireMethod(kind, "<clinit>", "V").implementation!!.instructions
        val mask = announcements.fold(0) { bits, name ->
            val label = init.indices.singleOrNull { init[it].stringReferenceOrNull() == name }
                ?: throw PatchException("Unknown announcement $name")
            val ordinal = (init.getOrNull(label + 1) as? NarrowLiteralInstruction)?.narrowLiteral
            if (ordinal == null || ordinal !in 0..30 ||
                init.getOrNull(label + 2)?.methodReferenceOrNull()?.toString() !=
                    "Ljava/lang/Enum;-><init>(Ljava/lang/String;I)V")
                throw PatchException("Unexpected announcement ordinal for $name")
            bits or (1 shl ordinal)
        }
        onboarding.addInstructionsWithLabels(
            0,
            """
                invoke-virtual {p0}, Ljava/lang/Enum;->ordinal()I
                move-result v0
                const v1, $mask
                ushr-int/2addr v1, v0
                and-int/lit8 v1, v1, 0x1
                if-eqz v1, :original
                const/4 v0, 0x0
                return v0
            """.trimIndent(),
            ExternalLabel("original", onboardingInstructions[0]),
        )

        // Both startup paths register the same anchors.
        val registries = if (isDecember) listOf("Ldc7;" to "<init>", "Lyc90;" to "y")
            else listOf("Lmj6;" to "<init>", "Lkz7;" to "M")
        val anchorType = if (isDecember) "Lcom/yandex/music/shared/bdui/trigger/ui/api/data/CommunicationTriggerAnchor;"
            else "Llj6;"
        val register = (if (isDecember) "Lbr1;->j" else "Lmf10;->r") + "(Ljava/lang/String;ZZ)$anchorType"
        val chargeRegister = (if (isDecember) "Lbr1;->k" else "Lmf10;->s") + "(ILjava/lang/String;)$anchorType"
        val automatic = listOf(
            "music-launch", "music-fullscreen-player", "music-for-you-tab", "music-collection-tab",
            "music-kids-tab", "music-concert-tab", "music-upsale-tab", "music-trends-tab",
            "music-book-tab", "music-podcast-tab", "music-take-charge",
        )
        for ((owner, name) in registries) {
            val method = requireMethod(owner, name, "V")
            val code = method.implementation!!.instructions
            for (anchor in automatic) {
                val index = code.indices.singleOrNull { code[it].stringReferenceOrNull() == anchor }
                    ?: throw PatchException("Missing automatic anchor $anchor in $owner")
                val call = index + if (code[index + 1].opcode == Opcode.CONST_4) 2 else 1
                val expected = if (anchor == "music-take-charge") chargeRegister else register
                if (code[call].methodReferenceOrNull()?.toString() != expected ||
                    code[call + 1].opcode == Opcode.MOVE_RESULT_OBJECT) {
                    throw PatchException("Unexpected registration for $anchor in $owner")
                }
                method.replaceInstruction(call, "nop")
            }
        }

        // Autoplay also checks an experiment independent of the anchor registry.
        // Use its normal screens-closed path when this patch removes music-launch.
        val autoplay = if (isDecember) requireMethod("Lp93;", "a", "Ljava/lang/Object;", "Lsr8;")
            else requireMethod("La13;", "a", "Ljava/lang/Object;", "Lin7;")
        val gate = autoplay.implementation!!.instructions
        val wait = gate.indexOfFirst { it.stringReferenceOrNull() == "waiting for music-launch anchor processing to finish" }
        val check = if (isDecember) "Ly9p;->p()Z" else "Ls6i;->j()Z"
        if (wait < 3 || gate[wait - 3].methodReferenceOrNull()?.toString() != check ||
            gate[wait - 2].opcode != Opcode.MOVE_RESULT || gate[wait - 1].opcode != Opcode.IF_EQZ ||
            gate.none { it.stringReferenceOrNull() == "waiting for screens to close" }) {
            throw PatchException("Missing autoplay launch gate")
        }
        val gateResult = (gate[wait - 2] as OneRegisterInstruction).registerA
        autoplay.replaceInstruction(wait - 2, "const/16 v$gateResult, 0x0")
    }
}

val hidePromoStoriesPatch = patch(
    name = "Hide promotional stories",
    description = "Closes promo story cards before loading slides, including links to these cards.",
    default = true,
) {
    targetMusic()
    execute {
        val create = requireMethod("Lru/yandex/music/cards/CardsActivity;", "onCreate", "V", "Landroid/os/Bundle;")
        val code = create.implementation!!.instructions
        if (code.first().opcode != Opcode.INVOKE_SUPER ||
            code.first().methodReferenceOrNull()?.name != "onCreate" ||
            code.none { it.stringReferenceOrNull() == "CardsActivity.promoId" } ||
            code.none { it.stringReferenceOrNull() == "CardsFragment.promoId" }) {
            throw PatchException("Unexpected promo story activity")
        }
        // Keep the Activity lifecycle contract, but never attach the promo fragment.
        create.addInstructions(1, """
            invoke-virtual {p0}, Landroid/app/Activity;->finish()V
            return-void
        """.trimIndent())
    }
}

val hidePlusPlaquePatch = patch(
    name = "Hide Plus badge notifications",
    description = "Suppresses automatic Plus badge notifications, including offers. Keeps the Plus button available.",
    default = true,
) {
    targetMusic()
    execute {
        val owner = if (isDecember) "Lr1b;" else "Lmm9;"
        val constructor = requireMethod(owner, "<init>", "V")
        val code = constructor.implementation!!.instructions
        if (code.size < 7 || code.first().stringReferenceOrNull() != "androidDisablePlaqueNotification" ||
            code[3].fieldReferenceOrNull()?.toString() != "Ljava/lang/Boolean;->FALSE:Ljava/lang/Boolean;" ||
            code[6].fieldReferenceOrNull()?.name != "e") {
            throw PatchException("Plus notification switch was not found")
        }
        val refresh = if (isDecember) requireMethod(owner, "c", "V", "Ltdf;")
            else requireMethod(owner, "d", "V", "Lrld;")
        val updates = refresh.implementation!!.instructions
        if (updates.none { it.fieldReferenceOrNull() == code[6].fieldReferenceOrNull() } ||
            updates[2].methodReferenceOrNull()?.toString() != "Ljava/lang/Boolean;->valueOf(Z)Ljava/lang/Boolean;") {
            throw PatchException("Unexpected Plus notification update")
        }
        // Start the notification flow disabled and ignore remote updates to this flag alone.
        constructor.replaceInstruction(3, "sget-object v0, Ljava/lang/Boolean;->TRUE:Ljava/lang/Boolean;")
        refresh.addInstructions(0, "return-void")
    }
}
