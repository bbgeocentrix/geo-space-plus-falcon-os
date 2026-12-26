package bb.geo.dual.space.plus.falcon.os.app

import java.io.File

/**
 * v3.41: gamepad preferences removed together with the pad (user request).
 * Only [posFile] remains because old saved layout files are cleaned up by
 * Main (reset positions) through this path; no pad config is read anymore.
 */
object PadPrefs {
    fun posFile(pkg: String): File = File(App.dir, "$pkg.padpos")
}
