package app.music

import app.morphe.patcher.patch.document
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.PatchException
import app.shared.childrenNamed

private const val PASSPORT_ACCOUNT_RESOURCE = "passport_account_type"
private const val MUSIC_PASSPORT_ACCOUNT_TYPE = "com.yandex.passport.musiccleanup.sso"

val isolatePassportAccountPatch = patch(
    name = "Use a separate Yandex ID account type",
    description = "Uses Passport's standalone SSO account type for the re-signed app. Sign in again inside Yandex Music.",
    default = true,
) {
    targetMusic()

    execute {
        document("res/values/strings.xml").use { strings ->
            val accountType = strings.documentElement.childrenNamed("string").singleOrNull {
                it.getAttribute("name") == PASSPORT_ACCOUNT_RESOURCE
            } ?: throw PatchException("Yandex ID account type resource was not found")
            if (accountType.textContent.trim() != "com.yandex.passport") {
                throw PatchException("Unexpected Yandex ID account type")
            }
            accountType.textContent = MUSIC_PASSPORT_ACCOUNT_TYPE
        }
    }
}
