# Shizuku starts this class by name in a privileged app_process process.
-keep class com.wuwa.config.manager.privilege.ShellUserService { public <init>(...); *; }
-keep class com.wuwa.config.manager.privilege.IShellService$Stub { *; }
-keep class com.wuwa.config.manager.privilege.IShellService$Stub$Proxy { *; }

# PrivilegeManager reflectively invokes the API's legacy process transport only on ROMs where
# Shizuku UserService cannot start. Keep the private method name used by getDeclaredMethod().
-keepclassmembers class rikka.shizuku.Shizuku {
    private static rikka.shizuku.ShizukuRemoteProcess newProcess(java.lang.String[], java.lang.String[], java.lang.String);
}

# Keep the Shizuku binder contract and runtime annotations intact while allowing
# the rest of the release app to be renamed and optimized by R8.
-keepattributes RuntimeVisibleAnnotations,RuntimeInvisibleAnnotations,AnnotationDefault,Signature,InnerClasses,EnclosingMethod
-keep interface com.wuwa.config.manager.privilege.IShellService { *; }
-keep class com.wuwa.config.manager.privilege.IShellService$Default { *; }

# org.json models are parsed explicitly; no reflection-based model keeps are required.

# The framework instantiates MainHook from META-INF/xposed/java_init.list. Keep it under its
# original name (the JNI symbol names depend on it) and keep its native methods.
-keep class com.wuwa.config.manager.hook.MainHook { *; }
-keepclasseswithmembernames class * {
    native <methods>;
}
-dontwarn io.github.libxposed.**
-adaptresourcefilecontents META-INF/xposed/java_init.list
-keep,allowoptimization public class * extends io.github.libxposed.api.XposedModule { public <init>(); }