package app.apps

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.*
import app.morphe.patcher.util.smali.ExternalLabel
import app.shared.*
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import org.w3c.dom.Element

private const val ani = "Lcom/swiftsoft/anixartd/"
private val anixart = AppBuild("com.swiftsoft.anixartd", "Anixart", mapOf("11.3" to 26122809, "11.2" to 26122510),
    "39b48a596669855f30acfcc1baf4d798d21a9b19bbf2af3ea5ea10d3e50c55af", ApkFileType.APK, 0x00AEB0)

val anixartAds = anixart.feature("Anixart - Hide ads",
    "Hides the bottom ad slot and locks its switch off. Skips episode and TV ads and disables two promotions in fresh configs. External players may show ads.") {
    hideBottomAdContainer()
    preventBottomAdRestore()
    lockBannerPreference()
    val bannerGate = when (packageMetadata.versionName) {
        "11.2" -> "I11Il1lI11"
        "11.3" -> "I11l11lll1"
        else -> throw PatchException("Unknown Anixart build")
    }
    // Limit this decision to the three banner branches. Keep the presenter and account state intact.
    val touched = mutableListOf<String>()
    for (method in mutableClassDefBy(ani + "ui/activity/MainActivity;").methods) {
        val code = method.implementation?.instructions ?: continue
        for (i in code.indices.reversed()) {
            if (code[i].methodReferenceOrNull()?.toString() != ani + "presentation/main/MainPresenter;->$bannerGate()Z") continue
            if (code[i + 1].opcode != Opcode.MOVE_RESULT) throw PatchException("Unexpected banner condition")
            val reg = (code[i + 1] as OneRegisterInstruction).registerA
            method.replaceInstruction(i + 1, "const/16 v$reg, 1")
            touched += method.name
        }
    }
    if (touched.size != 3 || touched.distinct().size != 3 || "onCreate" !in touched)
        throw PatchException("Unexpected Anixart banner sites: $touched")

    val interstitial = "Lcom/yandex/mobile/ads/interstitial/"
    val episodes = ani + "ui/fragment/main/episodes/EpisodesFragment;"
    skipAdsMethod(episodes, interstitial + "InterstitialAd;", "show")
    skipAdsMethod(episodes, interstitial + "InterstitialAdLoader;", "loadAd")
    skipAdsMethod(episodes, interstitial + "InterstitialAdLoader;", "<init>")
    skipAdsMethod(ani + "ui/activity/ad/TvAdLoader;", "Lcom/yandex/mobile/ads/nativeads/SliderAdLoader;", "loadAd")
    for (name in listOf("getKodikIframeAd", "getSponsorshipPromotion")) {
        val getter = requireMethod(ani + "network/response/config/TogglesResponse;", name, "Z")
        if (getter.implementation!!.instructions.first().opcode != Opcode.IGET_BOOLEAN)
            throw PatchException("Unexpected toggle $name")
        getter.addInstructions(0, "const/4 v0, 0\nreturn v0")
    }
    disableAdsProvider()
}

val anixartAnalytics = anixart.feature("Anixart - Limit analytics",
    "Limits AppMetrica, Firebase and screenshot tracking. Stops screen trails, episode telemetry and article hit reports. Keeps watch history sync.") {
    limitAnalytics()
    disableCapture("Lio/appmetrica/analytics/screenshot/impl/c;")
    val app = requireMethod(ani + "App;", "onCreate", "V")
    val init = app.implementation!!.instructions
    val trail = init.indices.singleOrNull { i ->
        init[i].opcode == Opcode.SGET_OBJECT && init[i].fieldReferenceOrNull()?.definingClass == ani + "utils/analytics/ScreenTrail;" &&
            init[i + 1].methodReferenceOrNull()?.name == "registerActivityLifecycleCallbacks"
    } ?: throw PatchException("Missing ScreenTrail lifecycle registration")
    app.replaceInstruction(trail + 1, "nop")
    app.replaceInstruction(trail, "nop")

    val events = mutableClassDefBy(ani + "utils/analytics/EpisodeTelemetryReporter;").methods.filter {
        it.returnType == "V" && !it.name.startsWith("<") && it.implementation != null
    }
    if (events.size != 6) throw PatchException("Unexpected episode telemetry methods")
    events.forEach { it.addInstructions(0, "return-void") }

    // Retain subscribeOn / observeOn and send completion to subscribers without making a request.
    val hit = mutableClassDefBy(ani + "repository/ArticleRepository;").methods.singleOrNull { method ->
        method.implementation?.instructions?.getOrNull(6)?.methodReferenceOrNull()?.let {
            it.definingClass == ani + "network/api/ArticleApi;" && it.name == "hits"
        } == true
    } ?: throw PatchException("Missing article hit report")
    val code = hit.implementation!!.instructions
    if (code[7].opcode != Opcode.MOVE_RESULT_OBJECT || code[9].methodReferenceOrNull()?.definingClass != "Lio/reactivex/Observable;")
        throw PatchException("Unexpected article hit pipeline")
    val reg = (code[7] as OneRegisterInstruction).registerA
    val empty = "Lio/reactivex/internal/operators/observable/ObservableEmpty;"
    val singleton = mutableClassDefBy(empty).fields.singleOrNull { it.type == empty && AccessFlags.STATIC.isSet(it.accessFlags) }
        ?: throw PatchException("Missing RxJava empty observable")
    hit.replaceInstruction(7, "sget-object v$reg, $singleton")
    for (i in 6 downTo 0) hit.replaceInstruction(i, "nop")
}

private fun skipAdsMethod(owner: String, adClass: String, adMethod: String) {
    val method = mutableClassDefBy(owner).methods.singleOrNull {
        it.returnType == "V" && it.parameterTypes.isEmpty() && it.implementation?.instructions?.any { instruction ->
            instruction.methodReferenceOrNull()?.let { call -> call.definingClass == adClass && call.name == adMethod } == true
        } == true
    } ?: throw PatchException("Missing Anixart ad call: $owner -> $adClass$adMethod")
    method.addInstructions(0, "return-void")
}

private fun hideBottomAdContainer() {
    val binding = ani + "databinding/ActivityMainBinding;"
    val relativeLayout = "Landroid/widget/RelativeLayout;"
    val constructor = mutableClassDefBy(binding).methods.singleOrNull {
        it.name == "<init>" && it.parameterTypes.map(CharSequence::toString).windowed(2)
            .count { pair -> pair == listOf("Lcom/yandex/mobile/ads/banner/BannerAdView;", relativeLayout) } == 1
    } ?: throw PatchException("Missing bottom ad container in main activity binding")
    val params = constructor.parameterTypes.map(CharSequence::toString)
    val containerParam = params.indexOf("Lcom/yandex/mobile/ads/banner/BannerAdView;") + 2
    val code = constructor.implementation!!.instructions
    if (containerParam != 8 || code.last().opcode != Opcode.RETURN_VOID)
        throw PatchException("Unexpected main activity binding constructor")
    // Keep references for the app's callbacks, but detach the slot from the bottom navigation.
    // The root parameter is dead after the last field assignment.
    constructor.addInstructionsWithLabels(code.lastIndex, """
        const/16 p1, 0x8
        invoke-virtual {p$containerParam, p1}, Landroid/view/View;->setVisibility(I)V
        invoke-virtual {p$containerParam}, Landroid/view/View;->getParent()Landroid/view/ViewParent;
        move-result-object p1
        if-eqz p1, :done
        check-cast p1, Landroid/view/ViewGroup;
        invoke-virtual {p1, p$containerParam}, Landroid/view/ViewGroup;->removeView(Landroid/view/View;)V
    """.trimIndent(), ExternalLabel("done", code.last()))

    // activity_main has separate layouts for phones and for two wide-screen configurations.
    for (name in listOf("v9", "58", "bH")) {
        document("res/$name.xml").use { layout ->
            val banners = layout.getElementsByTagName("com.yandex.mobile.ads.banner.BannerAdView")
            val slot = (banners.item(0)?.parentNode as? Element)
                ?.takeIf { banners.length == 1 && it.getAttribute("android:id") == "@id/mAdViewLayout" }
                ?: throw PatchException("Missing lower banner slot in activity_main ($name)")
            val label = slot.childrenNamed("TextView").singleOrNull {
                it.getAttribute("android:text") == "@string/label_ad"
            } ?: throw PatchException("Missing lower banner label in activity_main ($name)")
            label.removeAttribute("android:text")
            slot.setAttribute("android:visibility", "gone")
            slot.setAttribute("android:layout_height", "0dp")
        }
    }
}

private fun preventBottomAdRestore() {
    // Both paths rebuild the ad slot after inflation. ViewportSizeCalculator creates it without an ID.
    for (owner in listOf("DisplayCompat", "ViewportSizeCalculator")) {
        val restore = mutableClassDefBy(ani + "utils/ui/$owner;").methods.singleOrNull { method ->
            method.returnType == "V" && method.parameterTypes.singleOrNull()?.toString() == "Landroid/app/Activity;" &&
                method.implementation?.instructions?.any {
                    it.methodReferenceOrNull()?.toString() == "Landroid/view/ViewGroup;->addView(Landroid/view/View;)V"
                } == true
        } ?: throw PatchException("Missing Anixart bottom ad restoration in $owner")
        restore.addInstructions(0, "return-void")
    }
}

private fun lockBannerPreference() {
    val fragment = mutableClassDefBy(ani + "ui/fragment/main/preference/AdPreferenceFragment;")
    val init = fragment.methods.singleOrNull {
        it.implementation?.instructions?.any { instruction -> instruction.stringReferenceOrNull() == "ad_banner" } == true
    } ?: throw PatchException("Missing bottom banner preference")
    val code = init.implementation!!.instructions
    val key = code.indexOfFirst { it.stringReferenceOrNull() == "ad_banner" }
    val result = code.getOrNull(key + 2) as? OneRegisterInstruction
    if (result?.opcode != Opcode.MOVE_RESULT_OBJECT ||
        code[key + 3].opcode != Opcode.CHECK_CAST)
        throw PatchException("Unexpected bottom banner preference lookup")
    val preference = result.registerA
    val end = code.indexOfFirst { it.stringReferenceOrNull() == "ad_web_player" }
    if (end <= key) throw PatchException("Missing end of bottom banner preference setup")
    fun List<Int>.only(action: String) = singleOrNull()
        ?: throw PatchException("Unexpected bottom banner preference $action")
    fun sites(owner: String, type: String) = (key + 4 until end).filter { index ->
        val call = code[index].methodReferenceOrNull() ?: return@filter false
        val registers = code[index] as? FiveRegisterInstruction ?: return@filter false
        call.definingClass == owner && call.parameterTypes.singleOrNull()?.toString() == type &&
            call.returnType == "V" && registers.registerC == preference
    }
    val checked = sites("Landroidx/preference/TwoStatePreference;", "Z").only("check state")
    val enabled = sites("Landroidx/preference/Preference;", "Z").only("enabled state")
    val summary = sites("Landroidx/preference/Preference;", "Ljava/lang/CharSequence;").only("summary")
    val off = (code[enabled] as FiveRegisterInstruction).registerD
    val text = (code[summary] as FiveRegisterInstruction).registerD
    if (enabled != checked + 1 || summary <= enabled || code[summary - 1].opcode != Opcode.MOVE_RESULT_OBJECT)
        throw PatchException("Unexpected bottom banner preference state")
    init.replaceInstruction(summary - 1, "const-string v$text, \"Нижний баннер отключён патчем Morphe.\"")
    // The same constant false already disables the switch. Use it for the checked state too.
    init.replaceInstruction(checked, "invoke-virtual {v$preference, v$off}, ${code[checked].methodReferenceOrNull()}")
}
