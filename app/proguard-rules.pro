# ============================================================
# GEO-Space + Falcon OS — ProGuard / R8 rules
# Package: bb.geo.dual.space.plus.falcon.os.app
# Engine: NewBlackbox / BlackBox (virtual space)
# ============================================================

# --- Keep line numbers for crash logs (App.log / 30-line log) ---
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod
-keepattributes Exceptions,Deprecated

# --- GEO-Space host app (UI + services) ---
-keep class bb.geo.dual.space.plus.falcon.os.app.** { *; }
-keepclassmembers class bb.geo.dual.space.plus.falcon.os.app.** {
    public <init>(...);
    public *;
}

# Android components declared in manifest
-keep public class * extends android.app.Activity
-keep public class * extends android.app.Application
-keep public class * extends android.app.Service
-keep public class * extends android.content.BroadcastReceiver
-keep public class * extends android.content.ContentProvider
-keep public class * extends android.app.admin.DeviceAdminReceiver

# --- BlackBox core engine (must not obfuscate) ---
-keep class top.niunaijun.blackbox.** { *; }
-keep class top.niunaijun.jnihook.** { *; }
-keep class top.niunaijun.blackreflection.** { *; }

# Black reflection annotations + annotated members
-keep @top.niunaijun.blackreflection.annotation.BClass class * { *; }
-keep @top.niunaijun.blackreflection.annotation.BClassName class * { *; }
-keep @top.niunaijun.blackreflection.annotation.BClassNameNotProcess class * { *; }
-keepclasseswithmembernames class * {
    @top.niunaijun.blackreflection.annotation.BField.* <methods>;
    @top.niunaijun.blackreflection.annotation.BFieldNotProcess.* <methods>;
    @top.niunaijun.blackreflection.annotation.BFieldSetNotProcess.* <methods>;
    @top.niunaijun.blackreflection.annotation.BFieldCheckNotProcess.* <methods>;
    @top.niunaijun.blackreflection.annotation.BMethod.* <methods>;
    @top.niunaijun.blackreflection.annotation.BStaticField.* <methods>;
    @top.niunaijun.blackreflection.annotation.BStaticMethod.* <methods>;
    @top.niunaijun.blackreflection.annotation.BMethodCheckNotProcess.* <methods>;
    @top.niunaijun.blackreflection.annotation.BConstructor.* <methods>;
    @top.niunaijun.blackreflection.annotation.BConstructorNotProcess.* <methods>;
}

# Mirror / hidden API stubs used by BlackBox
-keep class mirror.** { *; }
-keep class black.** { *; }
-keep class black.android.** { *; }
-keep class black.com.** { *; }

# Framework-facing names BlackBox hooks by string/reflection
-keep class android.** { *; }
-keep class com.android.** { *; }

# --- JNI / native (libblackbox etc.) ---
-keepclasseswithmembernames class * {
    native <methods>;
}
-keep class * implements android.os.Parcelable {
    public static final ** CREATOR;
}
-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# --- Serialization / IPC used by virtual PM ---
-keepclassmembers class * implements java.io.Serializable {
    static final long serialVersionUID;
    private static final java.io.ObjectStreamField[] serialPersistentFields;
    private void writeObject(java.io.ObjectOutputStream);
    private void readObject(java.io.ObjectInputStream);
    java.lang.Object writeReplace();
    java.lang.Object readResolve();
}

# AIDL / Binder stubs
-keep class * extends android.os.Binder { *; }
-keep class * implements android.os.IInterface { *; }
-keepclassmembers class * extends android.os.Binder {
    public static final ** DESCRIPTOR;
    static ** asInterface(android.os.IBinder);
}

# --- MediaProjection / recording ---
-keep class android.media.** { *; }
-keep class android.hardware.display.** { *; }

# --- Don't warn on optional / platform stubs ---
-dontwarn top.niunaijun.**
-dontwarn mirror.**
-dontwarn black.**
-dontwarn com.android.internal.**
-dontwarn android.app.**
-dontwarn android.content.pm.**
-dontwarn java.lang.invoke.**

# --- Optional size optimization (safe) ---
-optimizations !code/simplification/arithmetic,!code/simplification/cast,!field/*,!class/merging/*
-optimizationpasses 5
-allowaccessmodification

# --- Kotlin ---
-keep class kotlin.** { *; }
-keep class kotlin.Metadata { *; }
-dontwarn kotlin.**
-keepclassmembers class **$WhenMappings { <fields>; }
-keepclassmembers class **$companion {
    <fields>;
    <methods>;
}
-assumenosideeffects class kotlin.jvm.internal.Intrinsics {
    static void checkParameterIsNotNull(java.lang.Object, java.lang.String);
    static void checkNotNullParameter(java.lang.Object, java.lang.String);
}
