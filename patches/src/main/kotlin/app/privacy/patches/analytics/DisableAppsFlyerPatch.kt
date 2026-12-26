// Originally ported from xob0t/morphe-patches (GPLv3), app/privacy/patches/analytics/DisableAppsFlyerPatch.kt
// Music also calls init and logEvent directly, independently of the manifest receiver.
package app.privacy.patches.analytics

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.patch.resourcePatch
import app.music.isDecember
import app.music.requireMethod
import app.privacy.patches.analytics.jl4ctuk.DISABLE_ANALYTICS_COMPATIBILITY
import app.shared.*
import com.android.tools.smali.dexlib2.Opcode
import java.util.logging.Logger

private const val APPS_FLYER_LIB_CLASS = "Lcom/appsflyer/AppsFlyerLib;"
private val logger = Logger.getLogger("DisableAppsFlyer")

private val disableAppsFlyerManifestPatch = resourcePatch {
    execute {
        document("AndroidManifest.xml").use { document ->
            val manifest = document.documentElement
            val application = manifest.childrenNamed("application").single()

            manifest.removeChildren(
                manifest.childrenNamed("uses-permission")
                    .filter { it.getAttribute("android:name") == "com.appsflyer.referrer.INSTALL_PROVIDER" },
            )

            val disabledComponents = application.disableComponentsByPrefix(
                "com.appsflyer.",
            )

            println("Disable AppsFlyer: disabled $disabledComponents manifest components.")
        }
    }
}

@Suppress("unused")
val disableAppsFlyerPatch = bytecodePatch(
    name = "Disable AppsFlyer",
    description = "Skips AppsFlyer startup, initialization, event logging and the install referrer receiver.",
    default = true,
) {
    compatibleWith(*DISABLE_ANALYTICS_COMPATIBILITY)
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

        // UrlActivity and event reporters can still reach the SDK after startup.
        val implementations = mutableListOf<String>()
        classDefForEach { if (it.superclass == APPS_FLYER_LIB_CLASS) implementations += it.type }
        val sdk = implementations.singleOrNull()
            ?: throw PatchException("Expected one AppsFlyer implementation, found ${implementations.size}")
        val methods = mutableClassDefBy(sdk).methods.filter { it.implementation != null }
        val init = methods.singleOrNull { it.name == "init" && it.returnType == APPS_FLYER_LIB_CLASS }
            ?: throw PatchException("Missing AppsFlyer init")
        init.addInstructions(0, "return-object p0")
        for (name in listOf("start", "logEvent")) {
            val overloads = methods.filter { it.name == name && it.returnType == "V" }
            if (overloads.isEmpty()) throw PatchException("Missing AppsFlyer $name")
            overloads.forEach { it.addInstructions(0, "return-void") }
            logger.info("AppsFlyer: disabled ${overloads.size} $name overloads")
        }
        logger.info("AppsFlyer: skipped startup instructions $begin..$end")
    }
}
