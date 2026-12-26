package app.music

import app.morphe.patcher.patch.ApkFileType
import app.morphe.patcher.patch.AppTarget
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.Compatibility
import app.morphe.patcher.patch.PatchBuilder
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch

private const val DECEMBER = "2026.12.2 #177gpr"
private const val NOVEMBER = "2026.11.2 #172gpr"

private val supportedBuilds = mapOf(DECEMBER to 24026621, NOVEMBER to 24026571)
private val musicCompatibility = Compatibility(
    name = "Yandex Music",
    packageName = "ru.yandex.music",
    apkFileType = ApkFileType.APKM,
    appIconColor = 0xFFCC00,
    signatures = setOf("aca405ded8b25cb2e8c6da69425d2b4307d087c1276fc06ad5942731ccc51dba"),
    // Manager queries "~any~<abi>" only when no patch names a specific version.
    // A named target alongside this one would restore the Google fallback.
    targets = listOf(AppTarget(version = null)),
)

private val checkMusicBuild = bytecodePatch {
    execute {
        val metadata = packageMetadata
        val version = metadata.versionName
        val code = metadata.versionCode
        if (metadata.packageName != musicCompatibility.packageName ||
            version !in supportedBuilds || supportedBuilds[version] != code.toIntOrNull()) {
            throw PatchException(
                "Unsupported Yandex Music build: $version ($code). " +
                    "Use $DECEMBER (24026621) or $NOVEMBER (24026571). " +
                    "«Любая версия» относится только к поиску. Ссылки на APKMirror есть в README Music Cleanup."
            )
        }
    }
}

internal fun PatchBuilder<*>.targetMusic() {
    compatibleWith(musicCompatibility)
    dependsOn(checkMusicBuild)
}

// The two December APKM variants have identical DEX files. Their resources differ.
internal val BytecodePatchContext.isDecember: Boolean
    get() = when (val version = packageMetadata.versionName) {
        DECEMBER -> true
        NOVEMBER -> false
        else -> throw PatchException("Unknown Yandex Music bytecode version: $version")
    }
