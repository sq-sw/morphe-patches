import app.morphe.patcher.patch.*
import kotlinx.serialization.json.*
import java.io.File
import java.util.jar.JarFile

private fun Compatibility.toJson() = buildJsonObject {
    put("packageName", packageName)
    put("name", name)
    put("description", description)
    put("apkFileType", apkFileType?.name)
    put("appIconColor", appIconColor?.let { "#%06X".format(it) })
    put("signatures", signatures?.let { JsonArray(it.sorted().map(::JsonPrimitive)) } ?: JsonNull)
    putJsonArray("targets") {
        for (target in targets.orEmpty()) addJsonObject {
            put("version", target.version)
            putJsonObject("versionCodes") {
                target.versionCodes.orEmpty().forEach { (abi, code) -> put(abi.name, code) }
            }
            put("isExperimental", target.isExperimental)
            put("minSdk", target.minSdk)
            put("description", target.description)
        }
    }
}

fun main() {
    val bundle = File("music-cleanup.mpp")
    val version = File("VERSION").readText().trim()
    JarFile(bundle).use {
        check(it.manifest.mainAttributes.getValue("Version") == version)
        check(it.getJarEntry("classes.dex").size > 0)
    }
    val patches = loadPatchesFromJar(setOf(bundle)).filter { it.name != null }.sortedBy { it.name }
    check(patches.isNotEmpty() && patches.distinctBy { it.name }.size == patches.size)
    // Manager takes the union of named targets across the source before building its search URL.
    val groups = patches.groupBy { it.compatibility.orEmpty().single().packageName }
    check(groups.keys == setOf("ru.yandex.music", "ru.yandex.mail", "ru.yandex.weatherplugin", "com.swiftsoft.anixartd"))
    val guards = groups.map { (id, features) ->
        check(features.size >= 2)
        val guard = features.map { it.dependencies.toSet() }.reduce { a, b -> a intersect b }.single()
        check(guard.name == null) { "Missing internal build check for $id" }
        guard
    }
    check(guards.distinct().size == groups.size)
    val targetVersions = mapOf(
        "ru.yandex.music" to null,
        "ru.yandex.mail" to "9.36.0",
        "ru.yandex.weatherplugin" to "26.12.31",
        "com.swiftsoft.anixartd" to "11.2",
    )
    for (patch in patches) {
        val app = patch.compatibility.orEmpty().single()
        val target = app.targets.orEmpty().single()
        val apk = app.packageName == "com.swiftsoft.anixartd"
        check(app.apkFileType == (if (apk) ApkFileType.APK else ApkFileType.APKM) &&
            app.signatures?.singleOrNull()?.matches(Regex("[a-fA-F0-9]{64}")) == true &&
            target.version == targetVersions.getValue(checkNotNull(app.packageName)) && target.versionCodes.isNullOrEmpty()) {
            "Unexpected download target in ${patch.name}"
        }
    }
    val catalog = buildJsonObject {
        put("version", version)
        putJsonArray("patches") {
            for (patch in patches) addJsonObject {
                put("name", patch.name)
                put("description", patch.description)
                put("default", patch.default)
                put("category", patch.category)
                put("dependencies", JsonArray(patch.dependencies.mapNotNull { it.name }.sorted().map(::JsonPrimitive)))
                put("compatiblePackages", JsonArray(patch.compatibility.orEmpty().map { it.toJson() }))
                check(patch.options.isEmpty()) { "Add option metadata for ${patch.name}" }
                put("options", JsonArray(emptyList()))
            }
        }
    }
    val json = Json { prettyPrint = true }
    File("patches-list.json").writeText(json.encodeToString(JsonElement.serializer(), catalog) + "\n")
}
