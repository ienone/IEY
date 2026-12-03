# JNA resolves native symbols, callback signatures and structure field names at runtime.
-keep class com.sun.jna.** { *; }
-keep class studio.iey.bindings.** extends com.sun.jna.Structure { *; }
-keep interface studio.iey.bindings.** extends com.sun.jna.Callback { *; }
-keepclasseswithmembers class studio.iey.bindings.** { native <methods>; }

# JNA also ships desktop window handles. Android never calls those AWT helpers.
-dontwarn java.awt.Component
-dontwarn java.awt.GraphicsEnvironment
-dontwarn java.awt.HeadlessException
-dontwarn java.awt.Window
