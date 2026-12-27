package app.apps

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.*
import app.shared.*
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction

private const val signature = "aca405ded8b25cb2e8c6da69425d2b4307d087c1276fc06ad5942731ccc51dba"
private val mail = AppBuild("ru.yandex.mail", "Yandex Mail", "9.36.0", 129350, signature, ApkFileType.APKM, 0xFFCC00)
private val weather = AppBuild("ru.yandex.weatherplugin", "Yandex Weather", "26.12.31", 260120031,
    signature, ApkFileType.APKM, 0x36A9EA)

val mailAds = mail.feature("Mail - Hide ads",
    "Turns off ad availability in Mail, including live updates. Does not filter actual messages.") {
    val ads = "Lcom/yandex/mail/ads/"
    val availability = ads + "availability/usecase/"
    val disabled = "sget-object v0, Ljava/lang/Boolean;->FALSE:Ljava/lang/Boolean;\nreturn-object v0"
    requireMethod(availability + "b;", "b", "Ljava/lang/Object;", "Lkotlin/coroutines/jvm/internal/ContinuationImpl;")
        .addInstructions(0, disabled)
    requireMethod(availability + "IsAdEnabledUseCase\$getIsAdEnabledFlow\$1;", "invokeSuspend",
        "Ljava/lang/Object;", "Ljava/lang/Object;").addInstructions(0, disabled)
    requireMethod(ads + "b;", "b", "Z").addInstructions(0, "const/4 v0, 0\nreturn v0")
    disableAdsProvider()
}

val weatherAds = weather.feature("Weather - Hide ads",
    "Disables forecast and feed ad flags, skips ad initialization and requests maps without ads.") {
    // All synchronous and coroutine checks read Advert.enabled and Advert.spaceFeedEnabled.
    val config = requireMethod("Lgv;", "<init>", "V", "Ljava/lang/String;", "Ljava/lang/Integer;",
        "Ljava/lang/Integer;", "Ljava/lang/String;", "Z", "Z", "I")
    val fields = config.implementation!!.instructions
    for (field in listOf("f", "e")) {
        val i = fields.indices.singleOrNull {
            fields[it].opcode == Opcode.IPUT_BOOLEAN && fields[it].fieldReferenceOrNull()?.toString() == "Lgv;->$field:Z"
        } ?: throw PatchException("Missing Weather advert flag $field")
        config.addInstructions(i, "const/16 v" + (fields[i] as OneRegisterInstruction).registerA + ", 0")
    }
    val init = requireMethod("Lup;", "a", "Ljava/lang/Object;", "Landroid/content/Context;", "Lx3a;", "Ld95;")
    if (init.implementation!!.instructions.none { it.stringReferenceOrNull() == "AdInitController" })
        throw PatchException("Unexpected Weather ad initializer")
    init.addInstructions(0, "sget-object v0, Lw0p;->a:Lw0p;\nreturn-object v0")

    val map = requireMethod("Lhmg;", "b", "Ljava/lang/String;", "Landroid/net/Uri\$Builder;", "Lkjg;", "Lwej;")
    val code = map.implementation!!.instructions
    val flag = code.indexOfFirst { it.stringReferenceOrNull() == "hide_ads" } - 4
    if (code.getOrNull(flag)?.fieldReferenceOrNull()?.toString() != "Lojg;->f:Ljava/lang/Boolean;")
        throw PatchException("Missing map hide_ads parameter")
    val reg = (code[flag] as OneRegisterInstruction).registerA
    map.replaceInstruction(flag, "sget-object v$reg, Ljava/lang/Boolean;->TRUE:Ljava/lang/Boolean;")
    disableAdsProvider()
}

private fun AppBuild.installFix(title: String) = feature("$title - Fix install conflict",
    "Removes the duplicate Yandex signature permission declaration. Keeps the permission request.") {
    document("AndroidManifest.xml").use {
        val root = it.documentElement
        val permission = root.childrenNamed("permission").singleOrNull { node ->
            node.getAttribute("android:name") == "com.yandex.permission.READ_CREDENTIALS"
        } ?: throw PatchException("Missing duplicate Yandex permission")
        root.removeChild(permission)
    }
}

private fun AppBuild.separateAccount(title: String) = feature("$title - Separate Yandex ID",
    "Uses a separate account type for the re-signed app. Sign in again inside the app.") {
    document("res/values/strings.xml").use {
        val account = it.documentElement.childrenNamed("string").singleOrNull { node ->
            node.getAttribute("name") == "passport_account_type"
        } ?: throw PatchException("Missing Passport account type")
        if (account.textContent.trim() != "com.yandex.passport") throw PatchException("Unexpected Passport account type")
        account.textContent = "com.yandex.passport." + title.lowercase() + "cleanup.sso"
    }
}

val mailInstall = mail.installFix("Mail")
val weatherInstall = weather.installFix("Weather")
val mailAccount = mail.separateAccount("Mail")
val weatherAccount = weather.separateAccount("Weather")
val mailAnalytics = mail.feature("Mail - Limit analytics",
    "Limits AppMetrica, advertising identifiers, Firebase and Sentry collection. Keeps push handlers.") {
    limitAnalytics(sentry = true)
}
val weatherAnalytics = weather.feature("Weather - Limit analytics",
    "Limits AppMetrica, advertising identifiers and Firebase collection. Keeps forecast location and push handlers.") {
    limitAnalytics()
}

private const val capture = "Stops Android screenshot callbacks and AppMetrica screenshot monitoring."
val mailCapture = mail.feature("Mail - Disable screenshot detection", capture) {
    disableCapture("Lwln;", "Lio/appmetrica/analytics/screenshot/impl/c;")
}
val weatherCapture = weather.feature("Weather - Disable screenshot detection", capture) {
    disableCapture("Llva;", "Lxxr;", "Lzxr;", "Lwf3;")
}

private const val network = "Stops known Passport VPN probes and limits SIM, carrier, Wi-Fi and DNS reads. May affect sign-in and region detection. Servers still see your IP."
val weatherNetwork = weather.feature("Weather - Limit network data", network) { limitYandexNetwork(weather = true) }
val mailNetwork = mail.feature("Mail - Limit network data", network) { limitYandexNetwork(weather = false) }
