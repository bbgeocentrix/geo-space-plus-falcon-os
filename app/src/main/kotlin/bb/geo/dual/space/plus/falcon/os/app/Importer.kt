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
                throw IOException("Not a readable APK / APKS / XAPK (damaged or encrypted file)")
            }
            archive.use { z ->
                if (z.getEntry("BundleConfig.pb") != null)
                    throw IOException("AAB files cannot be installed. Use an APK, APKS or XAPK.")
                if (z.getEntry("AndroidManifest.xml") == null) {
                    val all = Collections.list(z.entries()).filter { !it.isDirectory }
                    z.getEntry("manifest.json")?.let { m ->
                        pkgName = try {
                            JSONObject(z.getInputStream(m).bufferedReader().readText()).optString("package_name")
                        } catch (_: Exception) {
                            ""
                        }
                    }
                    var entries = all.filter { it.name.endsWith(".apk", true) }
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
            if (apks.isEmpty()) {
                val single = File(dir, "base.apk")
                if (!input.renameTo(single)) throw IOException("Cannot prepare APK")
                apks.add(single)
            }
            val names = listOf("base.apk", "base-master.apk", "$pkgName.apk", "universal.apk")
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
            if (result.success && pkg != null && obbNames.isNotEmpty()) {
                // PRIMARY: write OBB only into GEO-Space/Android/obb/<pkg>/
                val geoObb = Store.obbDir(c, pkg)
                ZipFile(input).use { z ->
                    for (n in obbNames) {
                        z.getEntry(n)?.let { entry ->
                            val name = File(n).name
                            save(z.getInputStream(entry), File(geoObb, name))
                        }
                    }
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
