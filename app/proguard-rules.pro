# LSPosed reads META-INF/xposed/java_init.list and loads this class by its original name.
-keep class io.github.dawndream0.silent.xposed.SilentModule { *; }
-keep class io.github.dawndream0.silent.SilentApp { *; }

# libxposed is provided by the framework at runtime (compileOnly).
-dontwarn io.github.libxposed.**

# Keep source/line metadata for readable crash reports in the release build.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
