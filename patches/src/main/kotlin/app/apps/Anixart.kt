package app.apps

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.*
import app.shared.*
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction

private const val ani = "Lcom/swiftsoft/anixartd/"
private val anixart = AppBuild("com.swiftsoft.anixartd", "Anixart", "11.2", 26122510,
    "39b48a596669855f30acfcc1baf4d798d21a9b19bbf2af3ea5ea10d3e50c55af", ApkFileType.APK, 0x00AEB0)

val anixartAds = anixart.feature("Anixart - Hide ads",
    "Collapses the main banner, skips episode and TV interstitials and disables two promotions in fresh configs. External players may show ads.") {
    // Limit this decision to the three banner branches. Keep the presenter and account state intact.
    val touched = mutableListOf<String>()
    for (method in mutableClassDefBy(ani + "ui/activity/MainActivity;").methods) {
        val code = method.implementation?.instructions ?: continue
        for (i in code.indices.reversed()) {
            if (code[i].methodReferenceOrNull()?.toString() != ani + "presentation/main/MainPresenter;->I11Il1lI11()Z") continue
            if (code[i + 1].opcode != Opcode.MOVE_RESULT) throw PatchException("Unexpected banner condition")
            val reg = (code[i + 1] as OneRegisterInstruction).registerA
            method.replaceInstruction(i + 1, "const/16 v$reg, 1")
            touched += method.name
        }
    }
    if (touched.size != 3 || touched.toSet() != setOf("onCreate", "II1lIIIl11", "lIIIl1Il"))
        throw PatchException("Unexpected Anixart banner sites: $touched")

    for (name in listOf("IlIIIll1I1", "IlllIIIl", "l1Il1l1ll")) {
        val method = requireMethod(ani + "ui/fragment/main/episodes/EpisodesFragment;", name, "V")
        if (method.implementation!!.instructions.none { it.methodReferenceOrNull()?.definingClass?.startsWith("Lcom/yandex/mobile/ads/") == true })
            throw PatchException("Missing episode ad call in $name")
        method.addInstructions(0, "return-void")
    }
    requireMethod(ani + "ui/activity/ad/TvAdLoader;", "II111111lI", "V").addInstructions(0, "return-void")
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
    limitAnalytics(anixart = true)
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
    hit.replaceInstruction(7, "sget-object v$reg, $empty->lI1II1Ill1:$empty")
    for (i in 6 downTo 0) hit.replaceInstruction(i, "nop")
}
