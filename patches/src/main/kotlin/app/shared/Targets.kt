package app.shared

import app.morphe.patcher.patch.*
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod

internal class AppBuild(
    val id: String,
    title: String,
    val version: String,
    val code: Int,
    signature: String,
    format: ApkFileType,
    color: Int,
) {
    private val app = Compatibility(
        name = title,
        packageName = id,
        apkFileType = format,
        appIconColor = color,
        signatures = setOf(signature),
        targets = listOf(AppTarget(version = if (format == ApkFileType.APK) version else null)),
    )
    private val guard = patch {
        execute {
            val meta = packageMetadata
            if (meta.packageName != id || meta.versionName != version || meta.versionCode.toIntOrNull() != code)
                throw PatchException("Expected $title $version ($code), got ${meta.packageName} ${meta.versionName} (${meta.versionCode})")
        }
    }

    fun feature(name: String, description: String, default: Boolean = true, apply: () -> Unit) =
        patch(name = name, description = description, default = default) {
            compatibleWith(app)
            dependsOn(guard)
            execute { apply() }
        }
}

internal fun requireMethod(owner: String, name: String, returnType: String, vararg parameters: String): MutableMethod =
    mutableClassDefBy(owner).methods.singleOrNull {
        it.name == name && it.returnType == returnType && it.implementation != null &&
            it.parameterTypes.map(CharSequence::toString) == parameters.toList()
    } ?: throw PatchException("Missing method: $owner->$name(${parameters.joinToString("")})$returnType")
