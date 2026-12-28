import re,shutil,pathlib,sys
e=pathlib.Path(sys.argv[1]); J=e/"Bcore/src/main/java/top/niunaijun/blackbox"
required=(J/"utils/LogSender.java",J/"BlackBoxCore.java",J/"app/configuration/ClientConfiguration.java")
missing=[str(p.relative_to(e)) for p in required if not p.is_file()]
if missing:
    raise SystemExit("Incompatible BlackBox engine tree; missing required files: " + ", ".join(missing))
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

# --- v3.25.0: Falcon OS runtime hooks ---
# 9) Attach the PSP gamepad + status overlay to every cloned activity.
#    AppInstrumentation.checkActivity() runs before onCreate, when the
#    activity window exists. Reflection keeps this safe if GameTools is absent.
appinst = J/"fake/delegate/AppInstrumentation.java"
ai = appinst.read_text()
anchor9 = "        ActivityManagerCompat.setActivityOrientation(activity, info.screenOrientation);\n"
assert anchor9 in ai, "AppInstrumentation anchor missing"
hook9 = anchor9 + """        // GEO-Space v3.25: PSP gamepad + status overlay for this clone.
        try {
            Class<?> gt = Class.forName("bb.geo.dual.space.plus.falcon.os.app.GameTools");
            gt.getMethod("attach", android.app.Activity.class, String.class)
              .invoke(null, activity, activity.getPackageName());
        } catch (Throwable ignore) {}
"""
appinst.write_text(ai.replace(anchor9, hook9, 1))
assert "GameTools" in appinst.read_text()

# 10) External data root -> GEO-Space/Android/data (host-side redirect).
#     BEnvironment.getExternalDataDir() is the single funnel the engine uses
#     for cloned external storage; point it at the GEO-Space primary folder
#     when that folder is writable, otherwise keep the engine default.
benv = J/"core/env/BEnvironment.java"
bs = benv.read_text()
old10 = """    public static File getExternalDataDir(String packageName, int userId) {
        return new File(getExternalUserDir(userId), String.format(Locale.CHINA, "Android/data/%s", packageName));
    }"""
assert old10 in bs, "BEnvironment.getExternalDataDir anchor missing"
new10 = """    public static File getExternalDataDir(String packageName, int userId) {
        // GEO-Space v3.25.1: primary folder is /storage/emulated/0/GEO-Space/.
        // Cloned external data lives under GEO-Space/Android/data/<pkg>/.
        // Decision is computed ONCE and cached: this funnel is called during
        // every clone launch, so it must never do disk I/O (mkdirs/probe file)
        // on the calling thread — that stalled launches on Android 14/15.
        // Only redirect when the GEO-Space root already exists and is writable
        // (created by Store.prepare on first launch); otherwise engine default.
        // v3.35: if the first check ran before GEO-Space existed, recheck
        // (cheap stat only) so the redirect starts working without a restart.
        if (!geoExternalDataOk) {
            try {
                File r = new File(android.os.Environment.getExternalStorageDirectory(), "GEO-Space/Android/data");
                if (r.isDirectory() && r.canWrite()) geoExternalDataOk = true;
            } catch (Throwable ignore) {}
        }
        if (geoExternalDataOk) {
            return new File(geoExternalDataRoot, packageName);
        }
        return new File(getExternalUserDir(userId), String.format(Locale.CHINA, "Android/data/%s", packageName));
    }

    private static volatile boolean geoExternalDataOk;
    private static final File geoExternalDataRoot;
    static {
        boolean ok = false;
        File root = null;
        try {
            root = new File(android.os.Environment.getExternalStorageDirectory(), "GEO-Space/Android/data");
            ok = root.isDirectory() && root.canWrite();
        } catch (Throwable ignore) {}
        geoExternalDataOk = ok;
        geoExternalDataRoot = root;
    }"""
benv.write_text(bs.replace(old10, new10, 1))
assert "GEO-Space/Android/data" in benv.read_text()

# 11) No Google Play Services dependency (v3.25.2).
#     The host app has NO play-services/firebase dependency and Falcon OS
#     notifications use the platform NotificationManager only. The engine's
#     GMS helpers must therefore never auto-install Google apps/services
#     into the virtual space or report GMS support: disable installGms and
#     force isSupportGms/isInstallGms to false. Clones that truly need GMS
#     can still be imported manually by the user as ordinary APKs.
core11 = J/"BlackBoxCore.java"
cs11 = core11.read_text()
old11a = """    public boolean isSupportGms() {
        return GmsCore.isSupportGms();
    }"""
new11a = """    public boolean isSupportGms() {
        // GEO-Space v3.25.2: no Play Services dependency by design.
        return false;
    }"""
assert old11a in cs11, "BlackBoxCore.isSupportGms anchor missing"
cs11 = cs11.replace(old11a, new11a, 1)
old11b = """    public InstallResult installGms(int userId) {
        return GmsCore.installGApps(userId);
    }"""
new11b = """    public InstallResult installGms(int userId) {
        // GEO-Space v3.25.2: never auto-install Google apps/services.
        // Falcon OS notifications use the platform NotificationManager,
        // so clones and the host work with or without GMS installed.
        return new InstallResult();
    }"""
assert old11b in cs11, "BlackBoxCore.installGms anchor missing"
cs11 = cs11.replace(old11b, new11b, 1)
core11.write_text(cs11)
assert "no Play Services dependency" in core11.read_text()
print("v3.25.2 hooks OK (GameTools attach + cached GEO-Space external data + no-GMS)")

# 12) Clone notifications: real-time + master switch (v3.27).
#     BNotificationManagerService forwards clone notifications live via the
#     host NotificationManager. Gate them on the host "notif_on" pref so
#     Menu -> Notifications OFF stops everything instantly, and never post
#     on Android 13+ without POST_NOTIFICATIONS (which silently drops the
#     post and can surface system prompts). No Play Services involved.
notif12 = J/"core/system/notification/BNotificationManagerService.java"
ns12 = notif12.read_text()
old12 = """    public void enqueueNotificationWithTag(int id, String tag, Notification notification, int userId) {
        ProcessRecord processByPid = BProcessManagerService.get().findProcessByPid(Binder.getCallingPid());
        if (processByPid == null)
            return;"""
new12 = """    public void enqueueNotificationWithTag(int id, String tag, Notification notification, int userId) {
        // GEO-Space v3.27: Falcon OS master notification switch.
        try {
            android.content.Context geoCtx = BlackBoxCore.getContext();
            if (geoCtx != null && !geoCtx.getSharedPreferences("s", 0).getBoolean("notif_on", true)) {
                return;
            }
            if (Build.VERSION.SDK_INT >= 33 && geoCtx != null
                    && geoCtx.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                    != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                return;
            }
        } catch (Throwable ignore) {}
        ProcessRecord processByPid = BProcessManagerService.get().findProcessByPid(Binder.getCallingPid());
        if (processByPid == null)
            return;"""
assert old12 in ns12, "BNotificationManagerService.enqueue anchor missing"
ns12 = ns12.replace(old12, new12, 1)
notif12.write_text(ns12)
assert "notif_on" in notif12.read_text()

# 13) WebView data-directory suffix fix (v3.27) — Facebook Lite & friends.
#     The engine used suffix "userId:pkg:process" containing ':' characters.
#     On many devices that creates an invalid/empty WebView data dir, so
#     WebView-heavy clones (Facebook Lite, Messenger Lite, news/social apps)
#     show a black screen or crash on start. Sanitize ':' -> '_' and guard
#     the call so a WebView failure can never kill the clone process.
athread13 = J/"app/BActivityThread.java"
as13 = athread13.read_text()
old13 = """        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            WebView.setDataDirectorySuffix(getUserId() + ":" + packageName + ":" + processName);
        }"""
new13 = """        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                WebView.setDataDirectorySuffix((getUserId() + ":" + packageName + ":" + processName).replace(":", "_"));
            } catch (Throwable ignore) {}
        }"""
assert old13 in as13, "BActivityThread WebView suffix anchor missing"
as13 = as13.replace(old13, new13, 1)
athread13.write_text(as13)
assert 'replace(":", "_")' in athread13.read_text()
print("v3.27 hooks OK (clone notification switch + WebView suffix fix)")


# 14) WebView provider visibility (v3.28) — Facebook Lite & friends.
#     Root cause of "not working" for WebView-heavy clones: the engine's two
#     WebView proxies (IWebViewUpdateServiceProxy, WebViewFactoryProxy) were
#     NEVER registered in HookManager, both getWho() return null, and their
#     fallbacks hand callers empty/null provider data. Worse, AppSystemEnv's
#     open-package list is missing Samsung/OnePlus WebView providers, so on
#     those phones the virtual PackageManager hides the phone's only WebView
#     provider and every WebView clone fails to start its web engine.
#     Fix, smallest safe set:
#       a) Add every known WebView provider package to AppSystemEnv so the
#          virtual PM delegates them to the REAL phone PackageManager.
#       b) Register IWebViewUpdateServiceProxy as a BinderInvocationStub on
#          the real "webviewupdate" service; fallbacks return the phone's
#          real provider (first installed known package) instead of empty.
#       c) WebViewFactoryProxy fallbacks: resolve the installed provider
#          package instead of hard-coding com.google.android.webview.
#     All lookups are guarded; a failure returns the previous safe value.
wv14 = J/"fake/service/IWebViewUpdateServiceProxy.java"
wv14s = wv14.read_text()
old14a = """import android.content.pm.PackageInfo;

import java.lang.reflect.Method;
import java.util.ArrayList;
"""
new14a = """import android.content.pm.PackageInfo;
import android.os.IBinder;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import black.android.os.BRServiceManager;
import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.fake.hook.BinderInvocationStub;
"""
assert old14a in wv14s, "IWebViewUpdateServiceProxy imports anchor missing"
wv14s = wv14s.replace(old14a, new14a, 1)
old14b = """public class IWebViewUpdateServiceProxy extends ClassInvocationStub {
    public static final String TAG = "IWebViewUpdateServiceProxy";

    public IWebViewUpdateServiceProxy() {
        super();
    }

    @Override
    protected Object getWho() {
        return null; 
    }

    @Override
    protected void inject(Object baseInvocation, Object proxyInvocation) {
        
    }
"""
new14b = """public class IWebViewUpdateServiceProxy extends BinderInvocationStub {
    public static final String TAG = "IWebViewUpdateServiceProxy";

    private static final String[] KNOWN_WEBVIEW_PACKAGES = {
            "com.google.android.webview",
            "com.android.webview",
            "com.samsung.android.webview",
            "com.huawei.webview",
            "com.oneplus.webview",
            "com.google.android.webview.beta",
            "com.google.android.webview.dev",
            "com.google.android.webview.canary"
    };

    public IWebViewUpdateServiceProxy() {
        super(BRServiceManager.get().getService("webviewupdate"));
    }

    /** GEO-Space v3.28: first WebView provider actually installed on this phone. */
    static PackageInfo findInstalledWebViewPackage() {
        try {
            android.content.Context ctx = BlackBoxCore.getContext();
            if (ctx == null) return null;
            for (String kp : KNOWN_WEBVIEW_PACKAGES) {
                try {
                    PackageInfo info = ctx.getPackageManager().getPackageInfo(kp, 0);
                    if (info != null) return info;
                } catch (Throwable ignore) {}
            }
        } catch (Throwable ignore) {}
        return null;
    }

    @Override
    protected Object getWho() {
        try {
            IBinder binder = BRServiceManager.get().getService("webviewupdate");
            if (binder == null) return null;
            Class<?> stubClass = Class.forName("android.webkit.IWebViewUpdateService$Stub");
            Method asInterface = stubClass.getMethod("asInterface", IBinder.class);
            return asInterface.invoke(null, binder);
        } catch (Throwable t) {
            Slog.w(TAG, "WebViewUpdateService: cannot reach real service", t);
            return null;
        }
    }

    @Override
    protected void inject(Object baseInvocation, Object proxyInvocation) {
        replaceSystemService("webviewupdate");
    }
"""
assert old14b in wv14s, "IWebViewUpdateServiceProxy class anchor missing"
wv14s = wv14s.replace(old14b, new14b, 1)
old14c = """            Slog.d(TAG, "WebViewUpdateService: Returning null to use system default");
            return null;"""
new14c = """            // GEO-Space v3.28: hand back the phone's real WebView provider
            // instead of null, which left clones with no web engine at all.
            PackageInfo installed14 = findInstalledWebViewPackage();
            if (installed14 != null) return installed14.packageName;
            Slog.d(TAG, "WebViewUpdateService: Returning null to use system default");
            return null;"""
assert old14c in wv14s, "GetCurrentWebViewPackage fallback anchor missing"
wv14s = wv14s.replace(old14c, new14c, 1)
old14d = """            Slog.d(TAG, "WebViewUpdateService: Returning empty array to prevent conflicts");
            return new PackageInfo[0];"""
new14d = """            // GEO-Space v3.28: never return an empty provider list.
            PackageInfo installed14 = findInstalledWebViewPackage();
            if (installed14 != null) return new PackageInfo[]{installed14};
            return new PackageInfo[0];"""
assert old14d in wv14s, "GetValidWebViewPackages fallback anchor missing"
wv14s = wv14s.replace(old14d, new14d, 1)
old14e = """            return new ArrayList<>();
        }
    }

    
    @ProxyMethod("getWebViewProviderInfo")"""
new14e = """            // GEO-Space v3.28: include the phone's real WebView provider.
            List<PackageInfo> list14 = new ArrayList<>();
            PackageInfo installed14 = findInstalledWebViewPackage();
            if (installed14 != null) list14.add(installed14);
            return list14;
        }
    }


    @ProxyMethod("getWebViewProviderInfo")"""
assert old14e in wv14s, "GetWebViewPackages fallback anchor missing"
wv14s = wv14s.replace(old14e, new14e, 1)
wv14.write_text(wv14s)
assert "findInstalledWebViewPackage" in wv14.read_text()

# 14b) WebViewFactoryProxy: installed-provider fallbacks (v3.28).
fac14 = J/"fake/service/WebViewFactoryProxy.java"
fs14 = fac14.read_text()
old14f = """            String defaultPackage = "com.google.android.webview";
            Slog.d(TAG, "WebViewFactory: Returning default WebView package: " + defaultPackage);
            return defaultPackage;"""
new14f = """            String defaultPackage = "com.google.android.webview";
            try {
                PackageInfo installed14 = IWebViewUpdateServiceProxy.findInstalledWebViewPackage();
                if (installed14 != null) defaultPackage = installed14.packageName;
            } catch (Throwable ignore) {}
            Slog.d(TAG, "WebViewFactory: Returning default WebView package: " + defaultPackage);
            return defaultPackage;"""
assert fs14.count(old14f) == 2, "WebViewFactoryProxy defaultPackage anchors missing"
fs14 = fs14.replace(old14f, new14f)
old14g = """            Slog.d(TAG, "WebViewFactory: Returning null to use system default");
            return null;
        }
    }

    
    @ProxyMethod("isWebViewSupported")"""
new14g = """            // GEO-Space v3.28: return the phone's real provider package info.
            try {
                PackageInfo installed14 = IWebViewUpdateServiceProxy.findInstalledWebViewPackage();
                if (installed14 != null) {
                    Slog.d(TAG, "WebViewFactory: Returning installed provider " + installed14.packageName);
                    return installed14;
                }
            } catch (Throwable ignore) {}
            Slog.d(TAG, "WebViewFactory: Returning null to use system default");
            return null;
        }
    }


    @ProxyMethod("isWebViewSupported")"""
assert old14g in fs14, "WebViewFactoryProxy getWebViewProviderInfo fallback anchor missing"
fs14 = fs14.replace(old14g, new14g, 1)
old14h = """            Slog.d(TAG, "WebViewFactory: Returning null to use system default");
            return null;
        }
    }

    
    @ProxyMethod("getWebViewProviderClass")"""
new14h = """            // GEO-Space v3.28: return the phone's real provider package info.
            try {
                PackageInfo installed14 = IWebViewUpdateServiceProxy.findInstalledWebViewPackage();
                if (installed14 != null) {
                    Slog.d(TAG, "WebViewFactory: Returning installed provider " + installed14.packageName);
                    return installed14;
                }
            } catch (Throwable ignore) {}
            Slog.d(TAG, "WebViewFactory: Returning null to use system default");
            return null;
        }
    }


    @ProxyMethod("getWebViewProviderClass")"""
assert old14h in fs14, "WebViewFactoryProxy getWebViewProviderPackageInfo fallback anchor missing"
fs14 = fs14.replace(old14h, new14h, 1)
fac14.write_text(fs14)
assert "findInstalledWebViewPackage" in fac14.read_text()

# 14c) AppSystemEnv: delegate ALL WebView providers to the real phone PM.
env14 = J/"core/env/AppSystemEnv.java"
es14 = env14.read_text()
old14i = """        sSystemPackages.add("com.huawei.webview");
"""
new14i = """        sSystemPackages.add("com.huawei.webview");
        // GEO-Space v3.28: every known WebView provider must stay visible to
        // clones via the real phone PackageManager (Samsung/OnePlus were
        // missing, black-screening WebView apps on those phones).
        sSystemPackages.add("com.samsung.android.webview");
        sSystemPackages.add("com.oneplus.webview");
"""
assert old14i in es14, "AppSystemEnv webview anchor missing"
es14 = es14.replace(old14i, new14i, 1)
env14.write_text(es14)
assert "com.samsung.android.webview" in env14.read_text()

# 14d) HookManager: actually register the WebView update-service proxy.
hook14 = J/"fake/hook/HookManager.java"
hs14 = hook14.read_text()
old14j = """import top.niunaijun.blackbox.fake.service.IWifiScannerProxy;"""
new14j = """import top.niunaijun.blackbox.fake.service.IWifiScannerProxy;
import top.niunaijun.blackbox.fake.service.IWebViewUpdateServiceProxy;"""
assert old14j in hs14, "HookManager import anchor missing"
hs14 = hs14.replace(old14j, new14j, 1)
old14k = """            addInjector(new IWifiScannerProxy());"""
new14k = """            addInjector(new IWifiScannerProxy());
            addInjector(new IWebViewUpdateServiceProxy());"""
assert old14k in hs14, "HookManager registration anchor missing"
hs14 = hs14.replace(old14k, new14k, 1)
hook14.write_text(hs14)
assert "new IWebViewUpdateServiceProxy()" in hook14.read_text()
print("v3.28 hooks OK (real WebView provider for clones)")

# 15) OBB + media roots -> GEO-Space/Android/{obb,media} (v3.34).
#     getExternalObbDir is the engine funnel for cloned OBB storage; point
#     it at GEO-Space/Android/obb/<pkg> when that folder is writable
#     (Store.prepare creates it), otherwise keep the engine default.
#     No getExternalMediaDir exists in this engine revision, so add one
#     next to getExternalDataDir for host-side media sync helpers.
benv15 = J/"core/env/BEnvironment.java"
bs15 = benv15.read_text()
old15 = """    public static File getExternalObbDir(String packageName, int userId) {
        return new File(getExternalUserDir(userId), String.format(Locale.CHINA, "Android/obb/%s", packageName));
    }"""
new15 = """    public static File getExternalObbDir(String packageName, int userId) {
        // GEO-Space v3.34: cloned OBB lives under GEO-Space/Android/obb/<pkg>/.
        // v3.35: recheck cheaply if the first probe ran before GEO-Space existed.
        if (!geoExternalObbOk) {
            try {
                File r = new File(android.os.Environment.getExternalStorageDirectory(), "GEO-Space/Android/obb");
                if (r.isDirectory() && r.canWrite()) geoExternalObbOk = true;
            } catch (Throwable ignore) {}
        }
        if (geoExternalObbOk) {
            return new File(geoExternalObbRoot, packageName);
        }
        return new File(getExternalUserDir(userId), String.format(Locale.CHINA, "Android/obb/%s", packageName));
    }

    private static volatile boolean geoExternalObbOk;
    private static final File geoExternalObbRoot;
    static {
        boolean ok = false;
        File root = null;
        try {
            root = new File(android.os.Environment.getExternalStorageDirectory(), "GEO-Space/Android/obb");
            ok = root.isDirectory() && root.canWrite();
        } catch (Throwable ignore) {}
        geoExternalObbOk = ok;
        geoExternalObbRoot = root;
    }

    /** GEO-Space v3.34: cloned media root GEO-Space/Android/media/<pkg>/. */
    public static File getExternalMediaDir(String packageName, int userId) {
        try {
            File root = new File(android.os.Environment.getExternalStorageDirectory(), "GEO-Space/Android/media");
            if (root.isDirectory() && root.canWrite()) {
                return new File(root, packageName);
            }
        } catch (Throwable ignore) {}
        return new File(getExternalUserDir(userId), String.format(Locale.CHINA, "Android/media/%s", packageName));
    }"""
assert old15 in bs15, "BEnvironment.getExternalObbDir anchor missing"
bs15 = bs15.replace(old15, new15, 1)
benv15.write_text(bs15)
assert "GEO-Space/Android/obb" in benv15.read_text()
assert "getExternalMediaDir" in benv15.read_text()
print("v3.34 hooks OK (GEO-Space OBB + media roots)")

# 16) Per-clone custom DPI (v3.41) + host notification auto-remove on clone close.
#     Main writes <pkg>.dpi (plain number) into the host filesDir/geo-space
#     before launch. AppInstrumentation.checkActivity() runs before
#     callActivityOnCreate, so scale the clone Activity Resources
#     Configuration there (densityDpi + scaledDensity + density). Host
#     display is untouched; no file = phone default, zero behavior change.
#     Also: when a clone process dies, cancel the host Falcon notification
#     tracked for that package (Notify.cloneEvent), in addition to the
#     engine's own deletePackageNotification() which already runs there.
appinst16 = J/"fake/delegate/AppInstrumentation.java"
ai16 = appinst16.read_text()
anchor16 = "        ActivityManagerCompat.setActivityOrientation(activity, info.screenOrientation);\n"
assert anchor16 in ai16, "AppInstrumentation DPI anchor missing"
hook16 = anchor16 + """        // GEO-Space v3.41: per-clone DPI from <pkg>.dpi written by Main.
        try {
            java.io.File dpiFile = new java.io.File(
                new java.io.File(activity.getApplicationContext().getFilesDir(), "geo-space"),
                activity.getPackageName() + ".dpi");
            if (dpiFile.isFile()) {
                String dpiText = new String(java.nio.file.Files.readAllBytes(dpiFile.toPath())).trim();
                int dpiVal = Integer.parseInt(dpiText);
                if (dpiVal >= 120 && dpiVal <= 640) {
                    android.content.res.Configuration cfg = new android.content.res.Configuration(
                        activity.getResources().getConfiguration());
                    float scale = dpiVal / (float) android.util.DisplayMetrics.DENSITY_DEFAULT;
                    cfg.densityDpi = dpiVal;
                    android.util.DisplayMetrics dm = activity.getResources().getDisplayMetrics();
                    dm.densityDpi = dpiVal;
                    dm.density = scale;
                    dm.scaledDensity = scale;
                    activity.getResources().updateConfiguration(cfg, dm);
                }
            }
        } catch (Throwable ignore) {}
"""
ai16 = ai16.replace(anchor16, hook16, 1)
# v3.41 comment refresh: pad is gone, only the status overlay remains.
ai16 = ai16.replace("// GEO-Space v3.25: PSP gamepad + status overlay for this clone.",
                    "// GEO-Space v3.41: status overlay for this clone (gamepad removed).")
appinst16.write_text(ai16)
assert ".dpi" in appinst16.read_text() and "densityDpi" in appinst16.read_text()

proc16 = J/"core/system/BProcessManagerService.java"
ps16 = proc16.read_text()
old16 = "            BNotificationManagerService.get().deletePackageNotification(record.getPackageName(), record.userId);"
assert old16 in ps16, "onProcessDie notification anchor missing"
new16 = old16 + """
            // GEO-Space v3.41: also remove the host Falcon notification
            // posted for this clone (Notify.cloneEvent) when it closes.
            try {
                Class<?> notifyCls = Class.forName("bb.geo.dual.space.plus.falcon.os.app.Notify");
                notifyCls.getMethod("cancelForPackage", android.content.Context.class, String.class)
                    .invoke(null, BlackBoxCore.getContext(), record.getPackageName());
            } catch (Throwable ignore) {}"""
ps16 = ps16.replace(old16, new16, 1)
proc16.write_text(ps16)
assert "cancelForPackage" in proc16.read_text()
print("v3.41 hooks OK (per-clone DPI + host notification auto-remove on clone close)")
