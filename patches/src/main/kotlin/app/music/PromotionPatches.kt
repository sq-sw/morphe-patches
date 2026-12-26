package app.music

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.util.smali.ExternalLabel
import app.shared.fieldReferenceOrNull
import app.shared.methodReferenceOrNull
import app.shared.stringReferenceOrNull
import com.android.tools.smali.dexlib2.Opcode

val hideFeedAdsPatch = bytecodePatch(
    name = "Hide ads in What to listen to",
    description = "Removes promotional banner blocks and skips Special and Featured cards carrying an ad disclaimer.",
    default = true,
) {
    compatibleWith(MUSIC_COMPATIBILITY)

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

        // Both mappers already use null for cards the feed should omit.
        val cards = if (isDecember) listOf(
            Triple("Lks10;", "Lrs10;", "j"),
            Triple("Lesf;", "Ltrf;", "g"),
        ) else listOf(
            Triple("Llvu;", "Lsvu;", "j"),
            Triple("Lyvd;", "Lovd;", "g"),
        )
        for ((owner, result, disclaimerField) in cards) {
            val mapper = requireMethod(owner, "a", result, "Landroid/content/Context;")
            val original = mapper.implementation!!.instructions
            val field = "$owner->$disclaimerField:Ljava/lang/String;"
            if (original.none { it.fieldReferenceOrNull()?.toString() == field }) {
                throw PatchException("Ad disclaimer field was not found in $owner")
            }
            mapper.addInstructionsWithLabels(
                0,
                """
                    iget-object v0, p0, $field
                    if-eqz v0, :original
                    invoke-virtual {v0}, Ljava/lang/String;->isEmpty()Z
                    move-result v0
                    if-nez v0, :original
                    const/4 v0, 0x0
                    return-object v0
                """.trimIndent(),
                ExternalLabel("original", original[0]),
            )
        }
    }
}

val hidePromotionalPopupsPatch = bytecodePatch(
    name = "Hide promotional pop-ups",
    description = "Skips feature announcements and automatic messages at launch, on music tabs and in the full-screen player.",
    default = true,
) {
    compatibleWith(MUSIC_COMPATIBILITY)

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
            "ARTISTS_TOP_ONBOARDING",
            "CONCERT_TAB_ONBOARDING",
        )
        val checks = announcements.joinToString("\n") { announcement ->
            """
                const-string v1, "$announcement"
                invoke-virtual {v1, v0}, Ljava/lang/String;->equals(Ljava/lang/Object;)Z
                move-result v1
                if-nez v1, :hide
            """.trimIndent()
        }
        onboarding.addInstructionsWithLabels(
            0,
            """
                invoke-virtual {p0}, Ljava/lang/Enum;->name()Ljava/lang/String;
                move-result-object v0
                $checks
                goto :original
                :hide
                const/4 v0, 0x0
                return v0
            """.trimIndent(),
            ExternalLabel("original", onboardingInstructions[0]),
        )

        // Both startup paths register the same anchors. Omitting them makes the normal
        // no-anchor path complete the launch gate before the network/cache wait.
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
    }
}

val hidePromoStoriesPatch = bytecodePatch(
    name = "Hide promotional stories",
    description = "Closes promo story cards before loading slides, including links to these cards.",
    default = true,
) {
    compatibleWith(MUSIC_COMPATIBILITY)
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

val hidePlusPlaquePatch = bytecodePatch(
    name = "Hide Plus badge notifications",
    description = "Suppresses automatic Plus badge notifications, including offers. Keeps the Plus button available.",
    default = true,
) {
    compatibleWith(MUSIC_COMPATIBILITY)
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
