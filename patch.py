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
# Native Dobby prebuilts in this engine exist for ARM ABIs only.
# Do not add x86/x86_64: Android.mk references Dobby/<abi>/libdobby.a,
# and the x86 prebuilts are absent from the repository.
for f in list((e/"Bcore").rglob("*.gradle*"))+list((e/"Bcore").rglob("Application.mk")):
    lines=[]
    for line in f.read_text().split("\n"):
        if "abiFilters" in line:
            line=re.sub(r",?\s*['\"]x86_64['\"]", "", line)
            line=re.sub(r",?\s*['\"]x86['\"]", "", line)
        if "APP_ABI" in line:
            line=re.sub(r"\s+x86_64?\b", "", line)
        lines.append(line)
    f.write_text("\n".join(lines))
print("patched OK (ARM-only native ABIs: arm64-v8a, armeabi-v7a; multi-split enabled)")
