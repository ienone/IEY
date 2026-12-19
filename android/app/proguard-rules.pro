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

# NIM 10.11.2 references build-time annotations absent from the published AAR.
-dontwarn com.netease.nimlib.aop.annotation.CostTime
-dontwarn com.netease.nimlib.apt.annotation.NIMService

# NimPairChat leaves SDKOptions.databaseEncryptKey unset. Only the optional
# encrypted database adapter references these SQLCipher classes.
-dontwarn net.zetetic.database.DatabaseErrorHandler
-dontwarn net.zetetic.database.sqlcipher.SQLiteDatabase$CursorFactory
-dontwarn net.zetetic.database.sqlcipher.SQLiteDatabase
-dontwarn net.zetetic.database.sqlcipher.SQLiteDatabaseHook
