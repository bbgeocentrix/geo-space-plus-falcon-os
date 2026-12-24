import re,shutil,pathlib,sys
e=pathlib.Path(sys.argv[1]); J=e/"Bcore/src/main/java/top/niunaijun/blackbox"
def sub(f,pat,new):
    s=f.read_text(); s,n=re.subn(pat,lambda m:new,s,count=1,flags=re.S)
    assert n==1,f"patch failed: {f.name}"; f.write_text(s)
# privacy: no log uploads, no injected-library hook
sub(J/"utils/LogSender.java",r"public static String send\(.*",'public static String send(String c, File f, String t) { return null; }\n}\n')
sub(J/"utils/LogSender.java",r'private static final String API_URL_TEMPLATE = "[^"]*";','')
sub(J/"BlackBoxCore.java",r"public void sendLogs\(String caption, boolean async, LogSendListener listener\) \{",'public void sendLogs(String caption, boolean async, LogSendListener listener) {\n        if (true) return;')
sub(J/"app/configuration/ClientConfiguration.java",r'return "-?\d+";','return "";')
(J/"closecode/Entry.java").write_text("package top.niunaijun.blackbox.closecode;\npublic class Entry { public static void attach() {} }\n")

# --- Multi-split APK support ---
# 1) After base is installed, ApplicationInfo gets splitSourceDirs from sibling *.apk in app dir
pmc = J/"core/system/pm/PackageManagerCompat.java"
s = pmc.read_text()
# inject split discovery right after ai.sourceDir = sourceDir;
needle = "        ai.sourceDir = sourceDir;\n        ai.uid = p.mExtras.appId;"
if needle not in s:
    # try alternate spacing
    needle = "ai.sourceDir = sourceDir;\n        ai.uid = p.mExtras.appId;"
assert needle in s, "PackageManagerCompat anchor missing"
inject = '''        ai.sourceDir = sourceDir;
        // GEO-Space: expose split APKs placed next to base.apk (APKS/XAPK multi)
        try {
            java.io.File appDir = new java.io.File(sourceDir).getParentFile();
            if (appDir != null && appDir.isDirectory()) {
                java.util.ArrayList<String> splits = new java.util.ArrayList<>();
                java.io.File[] kids = appDir.listFiles();
                if (kids != null) for (java.io.File kid : kids) {
                    String nm = kid.getName();
                    if (kid.isFile() && nm.endsWith(".apk") && !nm.equals("base.apk")
                            && !kid.getAbsolutePath().equals(sourceDir)) {
                        splits.add(kid.getAbsolutePath());
                    }
                }
                if (!splits.isEmpty()) {
                    ai.splitSourceDirs = splits.toArray(new String[0]);
                    ai.splitPublicSourceDirs = ai.splitSourceDirs;
                }
            }
        } catch (Throwable ignore) {}
        ai.uid = p.mExtras.appId;'''
# normalize to exact match used in file
s = s.replace(
    "        ai.sourceDir = sourceDir;\n        ai.uid = p.mExtras.appId;",
    inject, 1)
pmc.write_text(s)
assert "splitSourceDirs" in pmc.read_text()

# 2) CopyExecutor: also copy sibling split_*.apk from the source APK's directory into virtual app dir
ce = J/"core/system/pm/installer/CopyExecutor.java"
cs = ce.read_text()
# after setting baseCodePath, copy siblings
anchor = "                ps.pkg.baseCodePath = newFile.getAbsolutePath();"
assert anchor in cs, "CopyExecutor anchor missing"
extra = '''                ps.pkg.baseCodePath = newFile.getAbsolutePath();
                // GEO-Space: copy split APKs sitting next to the source base
                try {
                    java.io.File srcDir = origFile.getParentFile();
                    java.io.File dstDir = newFile.getParentFile();
                    if (srcDir != null && dstDir != null && srcDir.isDirectory()) {
                        java.io.File[] kids = srcDir.listFiles();
                        if (kids != null) for (java.io.File kid : kids) {
                            String nm = kid.getName();
                            if (!kid.isFile() || !nm.endsWith(".apk")) continue;
                            if (kid.getAbsolutePath().equals(origFile.getAbsolutePath())) continue;
                            java.io.File out = new java.io.File(dstDir, nm.startsWith("split") ? nm : ("split_" + nm));
                            if (!out.exists()) FileUtils.copyFile(kid, out);
                            out.setReadOnly();
                        }
                    }
                } catch (Throwable ignore) {}'''
cs = cs.replace(anchor, extra, 1)
ce.write_text(cs)
assert "split_" in ce.read_text()

# 3) Resources: add split asset paths so resources from config splits load
# PackageManagerCompat getResources adds only base — add splits too if present
if "addAssetPath(ps.pkg.baseCodePath)" in pmc.read_text():
    sub(pmc,
        r"BRAssetManager\.get\(assets\)\.addAssetPath\(ps\.pkg\.baseCodePath\);",
        '''BRAssetManager.get(assets).addAssetPath(ps.pkg.baseCodePath);
            try {
                java.io.File appDir = new java.io.File(ps.pkg.baseCodePath).getParentFile();
                if (appDir != null) {
                    java.io.File[] kids = appDir.listFiles();
                    if (kids != null) for (java.io.File kid : kids) {
                        if (kid.isFile() && kid.getName().endsWith(".apk")
                                && !kid.getAbsolutePath().equals(ps.pkg.baseCodePath)) {
                            BRAssetManager.get(assets).addAssetPath(kid.getAbsolutePath());
                        }
                    }
                }
            } catch (Throwable ignore) {}''')

# 4) Native libraries also live in split APKs (most games). Extract them all.
cs = ce.read_text()
anchor = "        if (option.isFlag(InstallOption.FLAG_STORAGE)) {"
assert anchor in cs, "CopyExecutor storage anchor missing"
libs = '''        // GEO-Space: extract native libs from split APKs too
        try {
            File libDir = BEnvironment.getAppLibDir(ps.pkg.packageName);
            java.util.List<File> extra = new java.util.ArrayList<>();
            if (option.isFlag(InstallOption.FLAG_SYSTEM)) {
                extra.add(new File(ps.pkg.baseCodePath));
                String[] parts = ps.pkg.applicationInfo == null ? null : ps.pkg.applicationInfo.splitSourceDirs;
                if (parts != null) for (String x : parts) extra.add(new File(x));
            } else {
                File[] kids = new File(ps.pkg.baseCodePath).getParentFile().listFiles();
                if (kids != null) for (File k : kids)
                    if (k.getName().endsWith(".apk") && !k.getAbsolutePath().equals(ps.pkg.baseCodePath)) extra.add(k);
            }
            for (File f : extra) NativeUtils.copyNativeLib(f, libDir);
        } catch (Throwable t) {
            t.printStackTrace();
        }
'''
ce.write_text(cs.replace(anchor, libs + anchor, 1))

# 5) Cloned system apps with no extracted libs on the host use the virtual lib folder
s = pmc.read_text()
anchor = "        if (!p.installOption.isFlag(InstallOption.FLAG_SYSTEM)) {\n            ai.nativeLibraryDir"
assert anchor in s, "nativeLibraryDir anchor missing"
repl = '''        String[] geoOwn = BEnvironment.getAppLibDir(ai.packageName).list();
        String[] geoHost = ai.nativeLibraryDir == null ? null : new java.io.File(ai.nativeLibraryDir).list();
        if (!p.installOption.isFlag(InstallOption.FLAG_SYSTEM)
                || (geoOwn != null && geoOwn.length > 0 && (geoHost == null || geoHost.length == 0))) {
            ai.nativeLibraryDir'''
pmc.write_text(s.replace(anchor, repl, 1))

# 6) WebView net::ERR_CACHE_MISS: WebView blocks all loads when the INTERNET check is denied.
NET = '''String geoPerm = (String) args[0];
            if ("android.permission.INTERNET".equals(geoPerm)
                    || "android.permission.ACCESS_NETWORK_STATE".equals(geoPerm)) {
                return PackageManager.PERMISSION_GRANTED;
            }
            '''
def grant(f, cls):
    s = f.read_text()
    pat = r'(class ' + cls + r' extends MethodHook \{.*?Object\[\] args\) throws Throwable \{\s*)'
    s, n = re.subn(pat, lambda m: m.group(1) + NET, s, count=1, flags=re.S)
    assert n == 1, f"network permission anchor missing: {cls}"
    f.write_text(s)
ipm = J/"fake/service/IPackageManagerProxy.java"
grant(ipm, "SimpleAudioPermissionHook")
grant(ipm, "CheckSelfPermission")
iam = J/"fake/service/IActivityManagerProxy.java"
grant(iam, "checkPermission")
# Android 15+ asks through checkPermissionForDevice
sub(iam, r'@ProxyMethod\("checkUriPermission"\)', '''@ProxyMethod("checkPermissionForDevice")
    public static class GeoCheckPermissionForDevice extends MethodHook {
        @Override
        protected Object hook(Object who, Method method, Object[] args) throws Throwable {
            ''' + NET + '''return method.invoke(who, args);
        }
    }

    @ProxyMethod("checkUriPermission")''')

# 7) Falcon-Os branding for the engine's service notification
daemon = J/"core/system/DaemonService.java"
for old, new in (('.setContentTitle("BlackBox Core")', '.setContentTitle("FALCON-Os")'),
                 ('.setContentText("Core services are running")', '.setContentText("Falcon-Os Are Running")'),
                 ('"BlackBox Daemon Service"', '"Falcon-Os Service"'),
                 ('"Keeps BlackBox core services running"', '"Keeps Falcon-Os running"')):
    sub(daemon, re.escape(old), new)
sub(J/"core/system/permission/XiaomiPermissionManager.java", '"BlackBox Core"', '"FALCON-Os"')

# 8) Recent apps list: "[B0]Name" becomes "[GEO-FO] Name" (other spaces: "[GEO-FO 2] Name")
sub(J/"utils/compat/TaskDescriptionCompat.java", re.escape('return String.format(Locale.CHINA, "[B%d]%s", userId, label);'),
    'return String.format(Locale.US, "[GEO-FO%s] %s", userId > 0 ? " " + (userId + 1) : "", label);')

shutil.rmtree(e/"app"); shutil.copytree("app",e/"app")
# Android resource merger accepts values resources only as .xml files.
# Rename a mis-suffixed but well-formed XML resource without discarding it.
import xml.etree.ElementTree as ET
values = e/"app/src/main/res/values"
if values.exists():
    for resource in sorted(values.rglob("*")):
        if not resource.is_file() or resource.suffix.lower() == ".xml":
            continue
        try:
            ET.parse(resource)
        except ET.ParseError as exc:
            raise SystemExit(f"Invalid values resource XML: {resource}: {exc}")
        target = resource.with_suffix(".xml")
        if target.exists():
            raise SystemExit(f"Cannot rename {resource}: {target} already exists")
        resource.rename(target)
assert not any("logs-sender-api" in p.read_text(errors="ignore") for p in e.rglob("*.java"))
# Build arm64-v8a, armeabi-v7a, x86 and x86_64. The Dobby prebuilts exist for ARM only,
# so x86 builds leave out Dobby and the one hook that uses it (device property spoof).
cpp = e/"Bcore/src/main/cpp"
def swap(f, old, new):
    s = f.read_text()
    assert s.count(old) == 1, f"patch failed: {f.name}: {old}"
    f.write_text(s.replace(old, new))
mk = cpp/"Android.mk"
swap(mk, "include $(CLEAR_VARS)\nLOCAL_MODULE := libdobby\nLOCAL_SRC_FILES := Dobby/$(TARGET_ARCH_ABI)/libdobby.a\ninclude $(PREBUILT_STATIC_LIBRARY)",
     "ifneq ($(filter arm64-v8a armeabi-v7a,$(TARGET_ARCH_ABI)),)\ninclude $(CLEAR_VARS)\nLOCAL_MODULE := libdobby\nLOCAL_SRC_FILES := Dobby/$(TARGET_ARCH_ABI)/libdobby.a\ninclude $(PREBUILT_STATIC_LIBRARY)\nendif")
swap(mk, "LOCAL_STATIC_LIBRARIES := libdobby xdl",
     "LOCAL_STATIC_LIBRARIES := xdl\nifneq ($(filter arm64-v8a armeabi-v7a,$(TARGET_ARCH_ABI)),)\nLOCAL_STATIC_LIBRARIES += libdobby\nendif")
spoof = cpp/"Utils/VirtualSpoof.cpp"
swap(spoof, "void install_property_get_hook() {\n", "void install_property_get_hook() {\n#if defined(__arm__) || defined(__aarch64__)\n")
s_ = spoof.read_text()
end = s_.index("__attribute__((constructor))")
head = s_[:end].rstrip()
assert head.endswith("}")
spoof.write_text(head[:-1] + "#endif\n}\n\n\n" + s_[end:])
swap(cpp/"Application.mk", "APP_ABI := armeabi-v7a arm64-v8a", "APP_ABI := armeabi-v7a arm64-v8a x86 x86_64")
sub(e/"Bcore/build.gradle", r"abiFilters 'arm64-v8a' , 'armeabi-v7a'", "abiFilters 'arm64-v8a', 'armeabi-v7a', 'x86', 'x86_64'")

# The engine's CPU check only knew ARM libraries.
abi = J/"utils/AbiUtils.java"
swap(abi, 'if (name.startsWith("lib/arm64-v8a")) {', 'if (name.startsWith("lib/x86_64/")) {\n                    mLibs.add("x86_64");\n                } else if (name.startsWith("lib/x86/")) {\n                    mLibs.add("x86");\n                } else if (name.startsWith("lib/arm64-v8a")) {')
swap(abi, 'return mLibs.contains("arm64-v8a");', 'return mLibs.contains(android.os.Build.CPU_ABI);')
swap(abi, 'return mLibs.contains("armeabi") || mLibs.contains("armeabi-v7a");',
     'return mLibs.contains(android.os.Build.CPU_ABI)\n                || (android.os.Build.CPU_ABI.startsWith("armeabi") && mLibs.contains("armeabi"));')
print("patched OK (arm64-v8a, armeabi-v7a, x86, x86_64; multi-split enabled)")
