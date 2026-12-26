package app.music

import app.morphe.patcher.patch.document
import app.morphe.patcher.patch.patch
import app.shared.childrenNamed
import app.shared.removeChildren

private const val YANDEX_CREDENTIALS_PERMISSION = "com.yandex.permission.READ_CREDENTIALS"

val fixYandexInstallConflictPatch = patch(
    name = "Fix install conflict with Yandex apps",
    description = "Removes the duplicate declaration of a Yandex signature permission so the re-signed app can coexist with Yandex Market.",
    default = true,
) {
    targetMusic()

    execute {
        document("AndroidManifest.xml").use { manifestDocument ->
            val manifest = manifestDocument.documentElement
            val declarations = manifest.childrenNamed("permission").filter {
                it.getAttribute("android:name") == YANDEX_CREDENTIALS_PERMISSION
            }
            // Leave the permission request and the existing owner's signature policy intact.
            manifest.removeChildren(declarations)
        }
    }
}
