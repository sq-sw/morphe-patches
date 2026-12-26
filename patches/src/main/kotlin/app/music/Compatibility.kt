package app.music

import app.morphe.patcher.patch.ApkFileType
import app.morphe.patcher.patch.AppTarget
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.Compatibility
import app.morphe.patcher.patch.PatchException

private const val DECEMBER = "2026.12.2 #177gpr"
private const val NOVEMBER = "2026.11.2 #172gpr"

internal val MUSIC_COMPATIBILITY = Compatibility(
    name = "Yandex Music",
    packageName = "ru.yandex.music",
    apkFileType = ApkFileType.APKM,
    appIconColor = 0xFFCC00,
    signatures = setOf("aca405ded8b25cb2e8c6da69425d2b4307d087c1276fc06ad5942731ccc51dba"),
    targets = listOf(
        AppTarget(
            version = DECEMBER, versionCode = 24026621, minSdk = 29,
            description = "APKMirror · APKM · arm64 480–640 dpi (Android 10+) / universal 120–480 dpi (Android 12L+)",
        ),
        AppTarget(
            version = NOVEMBER, versionCode = 24026571, minSdk = 24,
            description = "APKS · Android 7+",
        ),
    ),
)

// The two December APKM variants have identical DEX files. Their resources differ.
internal val BytecodePatchContext.isDecember: Boolean
    get() = when (val version = packageMetadata.versionName) {
        DECEMBER -> true
        NOVEMBER -> false
        else -> throw PatchException("Unknown Yandex Music bytecode version: $version")
    }
