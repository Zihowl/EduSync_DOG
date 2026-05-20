# Reglas de R8 para DOG.
# Objetivo: ofuscar el código de la app (incluida la lógica criptográfica
# y de colaboración) sin romper los frameworks que resuelven clases por
# reflexión o por nombre (Room, SQLCipher, WorkManager, etc.).

# --- Stack traces legibles en crash reports ---
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# --- Kotlin / Coroutines ---
-keepattributes *Annotation*, Signature, InnerClasses, EnclosingMethod
-keep class kotlin.Metadata { *; }
-dontwarn kotlinx.coroutines.**
-keepclassmembers class kotlinx.coroutines.** { volatile <fields>; }

# --- Room: entidades, DAOs y la BD generada usan reflexión ---
-keep class androidx.room.** { *; }
-keep @androidx.room.Entity class * { *; }
-keep @androidx.room.Dao interface * { *; }
-keep @androidx.room.Database class * { *; }
-keepclassmembers class * {
    @androidx.room.* <methods>;
    @androidx.room.* <fields>;
}
# Entidades de DOG (Room accede a sus campos por nombre)
-keep class dev.zihowl.dog.data.model.** { *; }

# --- SQLCipher (JNI por FQN) ---
-keep class net.sqlcipher.** { *; }
-keep class net.zetetic.** { *; }
-dontwarn net.sqlcipher.**
-dontwarn net.zetetic.**

# --- OkHttp / Okio ---
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-keepnames class okhttp3.internal.publicsuffix.PublicSuffixDatabase

# --- AndroidX Security Crypto ---
-keep class androidx.security.crypto.** { *; }

# --- WorkManager: Workers instanciados por nombre de clase ---
-keep class * extends androidx.work.Worker
-keep class * extends androidx.work.CoroutineWorker
-keep class * extends androidx.work.ListenableWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}

# --- Compose ---
-dontwarn androidx.compose.**

# Nota: NO se exime dev.zihowl.dog.** completo. El código sensible
# (SharedTaskCodec, BackupClient, lógica de cripto) debe ofuscarse
# porque solo es referenciado por nombre dentro de la propia app.
