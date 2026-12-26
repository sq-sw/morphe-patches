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
    val guard = patches.map { it.dependencies.toSet() }.reduce { a, b -> a intersect b }.single()
    check(guard.name == null) { "All Music patches must share the internal build check" }
    for (patch in patches) {
        val app = patch.compatibility.orEmpty().single()
        val target = app.targets.orEmpty().single()
        check(app.packageName == "ru.yandex.music" && app.apkFileType == ApkFileType.APKM &&
            !app.signatures.isNullOrEmpty() && target.version == null && target.versionCodes.isNullOrEmpty()) {
            "Unexpected Music download target in ${patch.name}"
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
