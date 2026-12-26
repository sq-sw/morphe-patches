// Originally ported from xob0t/morphe-patches (GPLv3), app/privacy/patches/analytics/DisableAppsFlyerPatch.kt
// Music also calls init and logEvent directly, independently of the manifest receiver.
package app.privacy.patches.analytics

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.document
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.music.isDecember
import app.music.requireMethod
import app.music.targetMusic
import app.shared.*
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.Opcode
import java.util.logging.Logger

private const val APPS_FLYER_LIB_CLASS = "Lcom/appsflyer/AppsFlyerLib;"
private val logger = Logger.getLogger("DisableAppsFlyer")

internal val disableAppsFlyerManifestPatch = patch {
    execute {
        document("AndroidManifest.xml").use { document ->
            val manifest = document.documentElement
            val application = manifest.childrenNamed("application").single()

            manifest.removeIntentQuery("com.appsflyer.referrer.INSTALL_PROVIDER")
            if (application.disableComponentsByPrefix("com.appsflyer.") != 1)
                throw PatchException("Expected one AppsFlyer install receiver")
        }
    }
}

private fun MutableMethod.flyerLookup(): Int {
    val code = implementation!!.instructions
    return code.indices.singleOrNull { i ->
        code[i].methodReferenceOrNull()?.toString() == "$APPS_FLYER_LIB_CLASS->getInstance()$APPS_FLYER_LIB_CLASS" &&
            code.getOrNull(i + 1)?.opcode == Opcode.MOVE_RESULT_OBJECT
    } ?: throw PatchException("Missing AppsFlyer lookup in $this")
}

// Keep the surrounding coroutine and its normal null-result handling intact.
private fun MutableMethod.skipAttribution(helper: MutableMethod) {
    val i = flyerLookup()
    val code = implementation!!.instructions
    if (code[i + 2].methodReferenceOrNull()?.toString() != "Ljava/lang/Object;->getClass()Ljava/lang/Class;" ||
        code[i + 3].opcode !in setOf(Opcode.IPUT, Opcode.IPUT_BOOLEAN) ||
        code[i + 4].methodReferenceOrNull()?.toString() != helper.toString() ||
        code[i + 5].opcode != Opcode.MOVE_RESULT_OBJECT || code[i + 6].opcode != Opcode.IF_NE)
        throw PatchException("Unexpected AppsFlyer attribution call in $this")
    val result = (code[i + 5] as OneRegisterInstruction).registerA
    replaceInstruction(i + 5, "const/16 v$result, 0x0")
    for (index in i + 4 downTo i) replaceInstruction(index, "nop")
}

@Suppress("unused")
val disableAppsFlyerPatch = patch(
    name = "Disable AppsFlyer",
    description = "Skips AppsFlyer startup, initialization, event logging and the install referrer receiver.",
    default = true,
) {
    targetMusic()
    dependsOn(disableAppsFlyerManifestPatch)

    execute {
        // R8 merged several unrelated startup tasks into the same coroutine.
        // Return Unit only at the getInstance() call belonging to AppsFlyer setup.
        val startup = requireMethod(
            if (isDecember) "Lkhg;" else "Lpie;",
            "invokeSuspend", "Ljava/lang/Object;", "Ljava/lang/Object;",
        )
        val code = startup.implementation!!.instructions
        val begin = code.indices.singleOrNull { i ->
            code[i].methodReferenceOrNull()?.toString() == "$APPS_FLYER_LIB_CLASS->getInstance()$APPS_FLYER_LIB_CLASS" &&
                code.getOrNull(i + 3)?.stringReferenceOrNull() == "appsflyersdk.com"
        } ?: throw PatchException("AppsFlyer setup was not found")
        val end = (begin until minOf(begin + 50, code.size - 2)).singleOrNull { i ->
            code[i].methodReferenceOrNull()?.toString() == "$APPS_FLYER_LIB_CLASS->start(Landroid/content/Context;)V" &&
                code[i - 1].methodReferenceOrNull()?.name == "init" &&
                code[i + 1].fieldReferenceOrNull()?.toString() == "Lkotlin/Unit;->a:Lkotlin/Unit;" &&
                code[i + 2].opcode == Opcode.RETURN_OBJECT
        } ?: throw PatchException("Unexpected AppsFlyer startup task")
        startup.addInstructions(begin, """
            sget-object v0, Lkotlin/Unit;->a:Lkotlin/Unit;
            return-object v0
        """.trimIndent())

        // A disabled SDK never answers the attribution coroutine. Return its existing
        // "no deferred link" result. Ordinary music URLs do not use this helper.
        val attribution = requireMethod(
            if (isDecember) "Lbky;" else "Le72;", if (isDecember) "E" else "B",
            "Ljava/lang/Object;", APPS_FLYER_LIB_CLASS, if (isDecember) "Lsr8;" else "Lin7;",
        )
        if (attribution.implementation!!.instructions.none {
                it.methodReferenceOrNull()?.toString() ==
                    "$APPS_FLYER_LIB_CLASS->subscribeForDeepLink(Lcom/appsflyer/deeplink/DeepLinkListener;)V"
            }) throw PatchException("Unexpected AppsFlyer attribution coroutine")
        attribution.addInstructions(0, "const/4 v0, 0x0\nreturn-object v0")

        // Avoid constructing the singleton on cold start, sign-in and direct URL opens.
        val url = "Lru/yandex/music/url/ui/UrlActivity;"
        requireMethod(if (isDecember) "Lila;" else "Ln99;", "invokeSuspend", "Ljava/lang/Object;", "Ljava/lang/Object;")
            .skipAttribution(attribution)
        val link = if (isDecember) requireMethod(url, "D", "Ljava/lang/Object;", "Lon50;", "Lsr8;")
            else requireMethod(url, "C", "Ljava/lang/Object;", url, "Lt3y;", "Lin7;")
        link.skipAttribution(attribution)
        val open = requireMethod(url, "onCreate", "V", "Landroid/os/Bundle;")
        val lookup = open.flyerLookup()
        if (open.implementation!!.instructions[lookup + 2].methodReferenceOrNull()?.toString() !=
            "$APPS_FLYER_LIB_CLASS->start(Landroid/content/Context;)V")
            throw PatchException("Unexpected AppsFlyer URL initialization")
        for (i in lookup + 2 downTo lookup) open.replaceInstruction(i, "nop")

        val login = requireMethod(if (isDecember) "Lhpe;" else "Le6c;", "invokeSuspend",
            "Ljava/lang/Object;", "Ljava/lang/Object;")
        val event = login.flyerLookup()
        val body = login.implementation!!.instructions
        if (body[event + 2].opcode != Opcode.IGET_OBJECT || body[event + 3].stringReferenceOrNull() != "AF_Login" ||
            body[event + 4].methodReferenceOrNull()?.toString() !=
                "$APPS_FLYER_LIB_CLASS->logEvent(Landroid/content/Context;Ljava/lang/String;Ljava/util/Map;)V" ||
            body[event + 5].stringReferenceOrNull() != "auto_login")
            throw PatchException("Unexpected AppsFlyer login event")
        for (i in event + 4 downTo event) login.replaceInstruction(i, "nop")

        val sdk = mutableClassDefBy("Lcom/appsflyer/internal/AFa1zSDK;")
        if (sdk.superclass != APPS_FLYER_LIB_CLASS) throw PatchException("Unexpected AppsFlyer implementation")
        val methods = sdk.methods.filter { it.implementation != null }
        val init = methods.singleOrNull { it.name == "init" && it.returnType == APPS_FLYER_LIB_CLASS }
            ?: throw PatchException("Missing AppsFlyer init")
        init.addInstructions(0, "return-object p0")
        for ((name, count) in mapOf("start" to 3, "logEvent" to 2)) {
            val overloads = methods.filter { it.name == name && it.returnType == "V" }
            if (overloads.size != count) throw PatchException("Unexpected AppsFlyer $name overloads")
            overloads.forEach { it.addInstructions(0, "return-void") }
            logger.info("AppsFlyer: disabled ${overloads.size} $name overloads")
        }
        logger.info("AppsFlyer: skipped startup instructions $begin..$end")
    }
}
