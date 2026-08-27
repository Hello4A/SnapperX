# ── SnapperX R8/ProGuard keep rules (HOOK-001 draft — DESIGN §55) ───────────────────────────────
# The release build currently ships with isMinifyEnabled=false; this file is the draft that lets R8 be
# turned on later WITHOUT breaking the Xposed entry point or the reflective (DexKit) hook targets.

# 1) libxposed API — provided by the LSPosed framework at runtime (compileOnly). Keep our contact
#    surface and do not warn about the missing implementation.
-keep class io.github.libxposed.api.** { *; }
-dontwarn io.github.libxposed.api.**

# 2) The Xposed module entry point is discovered BY NAME via META-INF/xposed/java_init.list.
#    It must survive shrinking/renaming exactly.
-keep class io.github.snapperx.hook.SnapperXModule { *; }

# 3) Around-observer callbacks (Hooker/Chain) are handed to the framework as synthetic lambda classes.
#    Keep the hook package's members so the intercept callbacks are not stripped.
-keepclassmembers class io.github.snapperx.hook.** { *; }

# 4) DexKit resolves com.miui.screenshot methods reflectively by structural signature, and loads a
#    native bridge. Keep the DexKit runtime. (DexKit Core is LGPL-3.0 — see THIRD_PARTY_NOTICES.)
-keep class org.luckypray.dexkit.** { *; }
-dontwarn org.luckypray.dexkit.**

# 5) We reflect on android.os.SystemProperties (ro.mi.os.version.name). Hidden platform API — keep the
#    reflective call intact and silence the framework-provided reference.
-dontwarn android.os.SystemProperties
