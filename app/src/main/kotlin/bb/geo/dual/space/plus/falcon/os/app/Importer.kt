package bb.geo.dual.space.plus.falcon.os.app

import android.content.Context
import android.net.Uri
import android.os.Build
import org.json.JSONObject
import top.niunaijun.blackbox.BlackBoxCore
import top.niunaijun.blackbox.core.env.BEnvironment
import top.niunaijun.blackbox.entity.pm.InstallResult
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.Collections
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** Imports APK / APKS / XAPK / APKM, including split APKs and XAPK OBB game data. */
object Importer {
    private fun save(input: InputStream, out: File) {
        input.use { i -> out.outputStream().use { o -> i.copyTo(o, 65536) } }
    }

    /** CPU type of this GEO-Space process. */
    @Suppress("DEPRECATION")
    private fun abi(): String = Build.CPU_ABI

    /** Skip CPU splits that this GEO-Space process cannot load. */
    private fun wrongCpuSplit(name: String): Boolean {
        val n = name.lowercase().replace('-', '_')
        val found = listOf("arm64_v8a", "armeabi_v7a", "armeabi", "x86_64", "x86")
            .firstOrNull { n.contains(it) } ?: return false
        val mine = abi().replace('-', '_')
        return found != mine && !(found == "armeabi" && mine == "armeabi_v7a")
    }

    private fun checkCpu(apks: List<File>) {
        val abis = HashSet<String>()
        for (a in apks) ZipFile(a).use { z ->
            for (e in Collections.list(z.entries())) {
                val p = e.name.split('/')
                if (p.size > 2 && p[0] == "lib" && e.name.endsWith(".so")) abis.add(p[1])
            }
        }
        if (abis.isEmpty()) return
        val mine = abi()
        if (mine in abis || (mine == "armeabi-v7a" && "armeabi" in abis)) return
        throw IOException("This app has no $mine code (it has ${abis.joinToString()}), so it cannot run here.")
    }

    private fun entriesSize(l: List<*>): Int = l.size

    fun isSplitName(name: String): Boolean {
        val n = name.lowercase()
        return n.startsWith("config.") || n.startsWith("split_") || n.startsWith("split.")
    }

    /** base.apk and its splits picked as separate files: bundle them and import as one app. */
    fun installSet(c: Context, files: List<Pair<Uri, String>>, userId: Int, room: Long): InstallResult {
        if (files.count { !isSplitName(it.second) } != 1)
            throw IOException("Select exactly one base APK together with its split APKs")
        val set = File(c.cacheDir, "set_${System.nanoTime()}.apks")
        try {
            ZipOutputStream(set.outputStream().buffered()).use { z ->
                for ((uri, name) in files) {
                    z.putNextEntry(ZipEntry(if (isSplitName(name)) name else "base.apk"))
                    (c.contentResolver.openInputStream(uri) ?: throw IOException("Cannot open $name"))
                        .use { it.copyTo(z, 65536) }
                    z.closeEntry()
                }
            }
            return install(c, Uri.fromFile(set), userId, room)
        } finally {
            set.delete()
        }
    }

    fun install(c: Context, uri: Uri, userId: Int, room: Long): InstallResult {
        val sourceName = uri.toString().substringBefore('?').lowercase()
        if (sourceName.endsWith(".exe"))
            throw IOException("EXE is a Windows program and cannot run in Android GEO-Space.")
        if (sourceName.endsWith(".ipa"))
            throw IOException("IPA is an iOS package and cannot run in Android GEO-Space.")
        // A new folder per import: the engine caches CPU checks by file path.
        val dir = File(c.cacheDir, "imp_${System.nanoTime()}").apply { mkdirs() }
        try {
            val input = File(dir, "input.bin")
            save(c.contentResolver.openInputStream(uri) ?: throw IOException("Cannot open file"), input)
            val apks = mutableListOf<File>()
            var pkgName = ""
            val obbNames = mutableListOf<String>()
            val archive = try {
                ZipFile(input)
            } catch (e: IOException) {
                throw IOException("Not a readable APK / APKS / XAPK / APKM (damaged or encrypted file). Zip the bundle again and retry.")
            }
            archive.use { z ->
                if (z.getEntry("BundleConfig.pb") != null)
                    throw IOException("AAB files cannot be installed. Use an APK, APKS or XAPK.")
                if (z.getEntry("AndroidManifest.xml") == null) {
                    val all = Collections.list(z.entries()).filter { !it.isDirectory }
                    (z.getEntry("manifest.json") ?: all.firstOrNull { it.name.endsWith("manifest.json", true) })?.let { m ->
                        pkgName = try {
                            // XAPK uses package_name; some APKM bundles use packageName / package.
                            val j = JSONObject(z.getInputStream(m).bufferedReader().readText())
                            j.optString("package_name").ifBlank {
                                j.optString("packageName").ifBlank { j.optString("package") }
                            }
                        } catch (_: Exception) {
                            ""
                        }
                    }
                    var entries = all.filter { it.name.endsWith(".apk", true) }
                    // APKM bundles sometimes nest one more zip level
                    // (e.g. base.apk.zip) — handled below via extracted set.
                    // bundletool .apks: use splits/, never mix in standalones/
                    val splits = entries.filter { it.name.startsWith("splits/") }
                    entries = if (splits.isNotEmpty()) splits
                    else entries.filter { !it.name.startsWith("standalones/") }
                    entries.forEachIndexed { n, e ->
                        var name = File(e.name).name
                        if (entries.size > 1 && wrongCpuSplit(name)) return@forEachIndexed
                        if (File(dir, name).exists()) name = "${n}_$name"
                        val out = File(dir, name)
                        save(z.getInputStream(e), out)
                        apks.add(out)
                    }
                    obbNames.addAll(all.filter { it.name.endsWith(".obb", true) }.map { it.name })
                }
            }
            // v3.26: if the bundle only contained a nested zip (some .apkm),
            // unpack one level and retry the same extraction once.
            if (apks.isEmpty()) {
                val nested = try { ZipFile(input) } catch (_: IOException) { null }
                nested?.use { z ->
                    val zipEntry = Collections.list(z.entries()).firstOrNull {
                        !it.isDirectory && it.name.endsWith(".zip", true)
                    }
                    if (zipEntry != null) {
                        val inner = File(dir, "inner.zip")
                        save(z.getInputStream(zipEntry), inner)
                        ZipFile(inner).use { iz ->
                            val innerEntries = Collections.list(iz.entries()).filter { !it.isDirectory && it.name.endsWith(".apk", true) }
                            val innerSplits = innerEntries.filter { it.name.startsWith("splits/") }
                            (if (innerSplits.isNotEmpty()) innerSplits else innerEntries).forEachIndexed { n, e ->
                                var nm = File(e.name).name
                                if (entriesSize(innerEntries) > 1 && wrongCpuSplit(nm)) return@forEachIndexed
                                if (File(dir, nm).exists()) nm = "${n}_$nm"
                                val out = File(dir, nm)
                                save(iz.getInputStream(e), out)
                                apks.add(out)
                            }
                            obbNames.addAll(Collections.list(iz.entries()).filter { !it.isDirectory && it.name.endsWith(".obb", true) }.map { it.name })
                        }
                    }
                }
            }
            if (apks.isEmpty()) {
                val single = File(dir, "base.apk")
                if (!input.renameTo(single)) throw IOException("Cannot prepare APK")
                apks.add(single)
            }
            val names = listOf("base.apk", "base-master.apk", "master.apk", "$pkgName.apk", "universal.apk", "standalone.apk")
            var base = names.firstNotNullOfOrNull { w -> apks.firstOrNull { it.name.equals(w, true) } }
            if (base == null) base = apks.sortedByDescending { it.length() }.firstOrNull {
                val n = it.name.lowercase()
                !n.startsWith("config") && !n.startsWith("split") &&
                    c.packageManager.getPackageArchiveInfo(it.absolutePath, 0) != null
            }
            if (base == null) throw IOException("No base APK found in this package")
            if (apks.sumOf { it.length() } > room) throw IOException("Storage limit reached")
            checkCpu(apks)
            Compat.tooNew(c, base.absolutePath)?.let { throw IOException(it) }
            if (base.name != "base.apk") {
                val renamed = File(dir, "base.apk")
                if (!renamed.exists() && base.renameTo(renamed)) base = renamed
            }
            // The patched engine copies the sibling split APKs and their native libraries.
            val result = BlackBoxCore.get().installPackageAsUser(base!!, userId)
            try {
                if (result.success) Notify.installOk(c, base!!.nameWithoutExtension, result.packageName ?: "?")
                else Notify.installFail(c, base!!.name, result.msg ?: "unknown")
            } catch (_: Throwable) {}
            val pkg = result.packageName
            // v3.34: importing an already-cloned/removed app re-links its
            // preserved GEO-Space files (data/obb/media) automatically.
            if (result.success && pkg != null) {
                try {
                    val restored = Store.restorePreservedFiles(c, pkg, userId)
                    if (restored) {
                        App.log("Importer: preserved files restored for $pkg")
                    }
                } catch (t: Throwable) {
                    App.logThrowable("Importer restore preserved", t)
                }
            }
            if (result.success && pkg != null && obbNames.isNotEmpty()) {
                // PRIMARY: write OBB only into GEO-Space/Android/obb/<pkg>/
                val geoObb = Store.obbDir(c, pkg)
                try {
                    ZipFile(input).use { z ->
                        for (n in obbNames) {
                            z.getEntry(n)?.let { entry ->
                                val name = File(n).name
                                save(z.getInputStream(entry), File(geoObb, name))
                            }
                        }
                    }
                } catch (_: Throwable) {
                    // OBB came from a nested zip; GEO-Space folder copy is best-effort here.
                }
                // ENGINE: auto-sync from GEO-Space so the virtual app can run
                Store.syncObbToEngine(c, pkg, userId)
                App.log("OBB → GEO-Space/Android/obb/$pkg (${obbNames.size}) + synced to engine")
            }
            return result
        } finally {
            dir.deleteRecursively()
        }
    }
}
