// Ported from Jl4cTuk/morphe-patches (GPLv3), app/template/patches/all/analytics/DisableAnalyticsDependency.kt.
package app.privacy.patches.analytics.jl4ctuk

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.document
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.music.targetMusic
import app.privacy.patches.analytics.disableAppsFlyerManifestPatch
import app.shared.*
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.Opcode
import java.util.logging.Logger

private val logger = Logger.getLogger("DisableAnalytics")

private const val APP_METRICA_API_CLASS = "Lio/appmetrica/analytics/AppMetrica;"
private const val APP_METRICA_CONFIG_CLASS = "Lio/appmetrica/analytics/AppMetricaConfig;"
private const val APP_METRICA_LIBRARY_ADAPTER_CLASS =
    "Lio/appmetrica/analytics/AppMetricaLibraryAdapter;"
private const val APP_METRICA_MODULES_FACADE_CLASS =
    "Lio/appmetrica/analytics/ModulesFacade;"
private const val APP_METRICA_IMPL_PREFIX = "Lio/appmetrica/analytics/impl/"

private data class MethodSignature(
    val name: String,
    val parameters: List<String>,
)

private fun Method.signature() = MethodSignature(
    name,
    parameterTypes.map(CharSequence::toString),
)

private fun Method.isPublicVoidImplementation() =
    returnType == "V" &&
        !name.startsWith("<") &&
        implementation != null &&
        AccessFlags.PUBLIC.isSet(accessFlags)

private fun MutableMethod.disable() {
    addInstructions(0, "return-void")
}

private fun disableConfigFlags(owner: String, flags: Set<String>) {
    val builder = owner.dropLast(1) + "\$Builder;"
    val constructors = mutableClassDefBy(owner).methods.filter {
        it.name == "<init>" && it.parameterTypes.singleOrNull()?.toString() in setOf(owner, builder)
    }
    if (constructors.size != 2) throw PatchException("Expected builder and copy constructors for $owner")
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

private val appMetricaFacadeRequirements = mapOf(
    APP_METRICA_API_CLASS to setOf(
        MethodSignature(
            "activate",
            listOf(
                "Landroid/content/Context;",
                "Lio/appmetrica/analytics/AppMetricaConfig;",
            ),
        ),
        MethodSignature("reportAppOpen", listOf("Ljava/lang/String;")),
        MethodSignature("reportEvent", listOf("Ljava/lang/String;")),
        MethodSignature(
            "reportError",
            listOf("Ljava/lang/String;", "Ljava/lang/Throwable;"),
        ),
        MethodSignature("sendEventsBuffer", emptyList()),
    ),
    APP_METRICA_LIBRARY_ADAPTER_CLASS to setOf(
        MethodSignature("activate", listOf("Landroid/content/Context;")),
        MethodSignature(
            "reportEvent",
            listOf(
                "Ljava/lang/String;",
                "Ljava/lang/String;",
                "Ljava/lang/String;",
            ),
        ),
    ),
    APP_METRICA_MODULES_FACADE_CLASS to setOf(
        MethodSignature(
            "reportEvent",
            listOf("Lio/appmetrica/analytics/ModuleEvent;"),
        ),
        MethodSignature("sendEventsBuffer", emptyList()),
    ),
)

private val appMetricaReporterRequirements = setOf(
    MethodSignature("reportEvent", listOf("Ljava/lang/String;")),
    MethodSignature(
        "reportEvent",
        listOf("Ljava/lang/String;", "Ljava/util/Map;"),
    ),
    MethodSignature(
        "reportError",
        listOf("Ljava/lang/String;", "Ljava/lang/Throwable;"),
    ),
    MethodSignature("sendEventsBuffer", emptyList()),
    MethodSignature("setDataSendingEnabled", listOf("Z")),
)

val disableAnalyticsManifestPatch = patch(
    name = "Disable analytics manifest components",
    description = "Removes advertising permissions and tracker queries, disables AppMetrica services and Firebase collection, and keeps push handlers.",
    default = true,
) {
    targetMusic()
    dependsOn(disableAppsFlyerManifestPatch)
    execute {
        document("AndroidManifest.xml").use { document ->
            val manifest = document.documentElement
            val application = manifest.childrenNamed("application").single()
            manifest.removeUsesPermissions(
                "com.google.android.gms.permission.AD_ID",
                "android.permission.ACCESS_ADSERVICES_AD_ID",
                "android.permission.ACCESS_ADSERVICES_ATTRIBUTION",
                "android.permission.ACCESS_ADSERVICES_TOPICS",
            )
            manifest.removeIntentQuery("com.yandex.android.advid.IDENTIFIER_SERVICE")
            for (queries in manifest.childrenNamed("queries")) {
                queries.removeChildren(queries.childrenNamed("provider").filter {
                    it.getAttribute("android:name") == "com.yandex.preinstallsatellite.appmetrica.AppMetricaContentProvider"
                })
            }
            // Music routes notification delivery, taps and expiry through com.yandex.metrica.push.
            // Keep those components, but skip the separate notification settings observer.
            val analytics = application.childrenNamed("provider", "service", "receiver").filter {
                val name = it.getAttribute("android:name")
                name.startsWith("io.appmetrica.analytics.") ||
                    name == "com.yandex.metrica.push.core.notification.MetricaPushNotificationStatusChangeHandler"
            }
            if (analytics.size != 4) throw PatchException("Unexpected AppMetrica manifest components")
            application.removeChildren(analytics)
            application.disableComponentsByName("com.google.firebase.sessions.SessionLifecycleService")
            for (key in listOf(
                "io.appmetrica.analytics.auto_tracking_enabled",
                "io.appmetrica.analytics.location_tracking_enabled",
                "firebase_analytics_collection_enabled",
                "firebase_crashlytics_collection_enabled",
                "firebase_performance_collection_enabled",
                "firebase_performance_logcat_enabled",
                "firebase_data_collection_default_enabled",
                "google_analytics_adid_collection_enabled",
                "google_analytics_deferred_deep_link_enabled",
            )) application.setApplicationMetaData(key, "false")
        }
    }
}

val disableAnalyticsDependency = patch(
    name = "Disable analytics libraries",
    description = "Limits AppMetrica reporting, location and ad identifier tracking. Suppresses push analytics without removing notification actions.",
    default = true,
) {
    targetMusic()
    execute {
        val pushReports = mutableClassDefBy("Lcom/yandex/metrica/push/YandexMetricaPushTracker;")
            .methods.filter { it.name.startsWith("report") && it.isPublicVoidImplementation() }
        if (pushReports.size != 54) throw PatchException("Unexpected push analytics methods")
        pushReports.forEach(MutableMethod::disable)

        disableConfigFlags(APP_METRICA_CONFIG_CLASS, setOf(
            "dataSendingEnabled", "locationTracking", "advIdentifiersTracking",
            "sessionsAutoTrackingEnabled", "appOpenTrackingEnabled",
        ))
        disableConfigFlags("Lio/appmetrica/analytics/ReporterConfig;", setOf("dataSendingEnabled"))

        for ((type, requirements) in appMetricaFacadeRequirements) {
            val methods = mutableClassDefBy(type).methods.filter(Method::isPublicVoidImplementation)
            if (!methods.map { it.signature() }.containsAll(requirements))
                throw PatchException("Unexpected AppMetrica facade $type")
            for (method in methods) {
                when {
                    type == APP_METRICA_API_CLASS && method.name == "activate" -> Unit
                    type == APP_METRICA_API_CLASS && method.name == "setDataSendingEnabled" -> {
                        if (!AccessFlags.STATIC.isSet(method.accessFlags) || method.parameterTypes.singleOrNull()?.toString() != "Z")
                            throw PatchException("Unexpected AppMetrica data sending setter")
                        method.addInstructions(0, "const/4 p0, 0x0")
                    }
                    else -> method.disable()
                }
            }
        }

        // Both supported releases ship the same SDK. Verify its contracts and subclasses
        // directly, without building a hierarchy of every class in the app on the phone.
        val roots = listOf("Fd", "x3", "Jk", "Kk", "Om", "Xk", "ce")
        val children = mapOf("Id" to "x3", "de" to "x3", "ae" to "Kk")
        var count = 0
        for (name in roots + children.keys) {
            val cls = mutableClassDefBy("$APP_METRICA_IMPL_PREFIX$name;")
            val methods = cls.methods.filter(Method::isPublicVoidImplementation)
            val parent = children[name]
            if (parent == null) {
                if (!methods.map { it.signature() }.containsAll(appMetricaReporterRequirements))
                    throw PatchException("Unexpected reporter contract: $name")
            } else if (cls.superclass != "$APP_METRICA_IMPL_PREFIX$parent;") {
                throw PatchException("Unexpected reporter superclass: $name")
            }
            methods.forEach(MutableMethod::disable)
            count += methods.size
        }
        if (count != 287) throw PatchException("Unexpected number of AppMetrica reporter methods: $count")
        logger.info("Disabled $count AppMetrica reporter methods and ${pushReports.size} push reports")
    }
}
