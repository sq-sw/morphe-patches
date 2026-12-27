package app.apps

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.*
import app.shared.*
import com.android.tools.smali.dexlib2.Opcode

private const val sdk = "Lio/appmetrica/analytics/"

internal fun disableAdsProvider() {
    document("AndroidManifest.xml").use {
        val app = it.documentElement.childrenNamed("application").single()
        if (app.disableComponentsByName("com.yandex.mobile.ads.core.initializer.YandexAdsInitializeProvider") != 1)
            throw PatchException("Expected one Yandex Ads startup provider")
    }
}

internal fun limitAnalytics(anixart: Boolean = false, sentry: Boolean = false) {
    disableConfigFlags(sdk + "AppMetricaConfig;", setOf(
        "dataSendingEnabled", "locationTracking", "advIdentifiersTracking", "sessionsAutoTrackingEnabled",
        "appOpenTrackingEnabled", "crashReporting", "nativeCrashReporting", "anrMonitoring",
    ))
    disableConfigFlags(sdk + "ReporterConfig;", setOf("dataSendingEnabled"), if (anixart) 1 else 2)

    // Keep activation, startup callbacks and push delivery. Only intercept outbound events and tracking.
    val reporters = if (anixart) listOf("Fc", "Hj", "Mh", "Nh", "r2", "Ia")
        else listOf("K2", "Td", "Vc", "Yj", "Zj", "mk", "om", "rd", "Bb")
    val facades = listOf("AppMetrica", "AppMetricaLibraryAdapter", "ModulesFacade", "push/AppMetricaPushTracker")
    val block = setOf("enableActivityAutoTracking", "sendEventsBuffer", "setUserProfileID",
        "putErrorEnvironmentValue", "putAppEnvironmentValue", "setLocation", "setLocationTracking",
        "setDataSendingEnabled", "setAdvIdentifiersTracking", "resumeSession")
    for (name in facades + reporters.map { "impl/$it" }) {
        val methods = mutableClassDefBy("$sdk$name;").methods.filter {
            it.returnType == "V" && it.implementation != null && (it.name.startsWith("report") || it.name in block)
        }
        if (name in facades && methods.none { it.name.startsWith("report") })
            throw PatchException("Missing reports in $name")
        methods.forEach { it.addInstructions(0, "return-void") }
    }

    document("AndroidManifest.xml").use {
        val root = it.documentElement
        val app = root.childrenNamed("application").single()
        root.removeUsesPermissions("com.google.android.gms.permission.AD_ID", "android.permission.ACCESS_ADSERVICES_AD_ID",
            "android.permission.ACCESS_ADSERVICES_ATTRIBUTION", "android.permission.ACCESS_ADSERVICES_TOPICS")
        root.removeIntentQuery("com.yandex.android.advid.IDENTIFIER_SERVICE")
        for (queries in root.childrenNamed("queries")) {
            queries.removeChildren(queries.childrenNamed("provider").filter { provider ->
                provider.getAttribute("android:name") == "com.yandex.preinstallsatellite.appmetrica.AppMetricaContentProvider"
            })
        }
        app.removeChildren(app.childrenNamed("service", "provider", "receiver").filter { component ->
            val name = component.getAttribute("android:name")
            name.startsWith("io.appmetrica.analytics.internal.") ||
                name == "io.appmetrica.analytics.push.internal.receiver.AppMetricaPushNotificationStatusChangeHandler"
        })
        app.setApplicationMetaData("firebase_analytics_collection_deactivated", "true")
        for (key in listOf("firebase_analytics_collection_enabled", "firebase_crashlytics_collection_enabled",
            "firebase_performance_collection_enabled", "io.appmetrica.analytics.auto_tracking_enabled",
            "io.appmetrica.analytics.location_tracking_enabled")) app.setApplicationMetaData(key, "false")
        if (sentry) {
            app.setApplicationMetaData("io.sentry.enabled", "false")
            app.disableComponentsByName("io.sentry.android.core.SentryInitProvider", "io.sentry.ndk.SentryNdkPreloadProvider")
        }
    }
}

internal fun disableCapture(vararg owners: String) {
    val calls = mutableMapOf("registerScreenCaptureCallback" to 0, "unregisterScreenCaptureCallback" to 0)
    for (owner in owners) {
        for (method in mutableClassDefBy(owner).methods) {
            val code = method.implementation?.instructions ?: continue
            for (i in code.indices.reversed()) {
                val call = code[i].methodReferenceOrNull() ?: continue
                if (call.definingClass != "Landroid/app/Activity;" || call.name !in calls) continue
                if (call.returnType != "V" || code[i].opcode != Opcode.INVOKE_VIRTUAL)
                    throw PatchException("Unexpected screen capture call")
                method.replaceInstruction(i, "nop")
                calls[call.name] = calls.getValue(call.name) + 1
            }
        }
    }
    if (calls.values.any { it != (if (owners.size == 1) 1 else 2) })
        throw PatchException("Unexpected capture callbacks: $calls")
    val entry = sdk + "screenshot/internal/ScreenshotClientModuleEntryPoint"
    requireMethod("$entry;", "onActivated", "V").addInstructions(0, "return-void")
    requireMethod("$entry\$configUpdateListener\$1;", "onServiceConfigUpdated", "V",
        sdk + "modulesapi/internal/client/ModuleServiceConfig;").addInstructions(0, "return-void")
    document("AndroidManifest.xml").use { it.documentElement.removeUsesPermissions("android.permission.DETECT_SCREEN_CAPTURE") }
}
