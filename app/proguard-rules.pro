# SmartWimbox R8 rules.
# Wimb0x: protokol WinBox, hindari risiko refleksi/enum lookup yang terpangkas.
-keep class tik.foundation.** { *; }
# Model data yang dipakai OpenUI (decoder hasil KSP) dan kotlinx.serialization.
-keep class id.smartwimbox.ui.components.** { *; }
-keep class id.smartwimbox.domain.tools.** { *; }
-keep class id.smartwimbox.domain.actions.** { *; }
-keepclassmembers @kotlinx.serialization.Serializable class id.smartwimbox.** {
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}
-keepattributes *Annotation*, InnerClasses, Signature
# Worker dibuat lewat refleksi oleh WorkManager.
-keep class * extends androidx.work.ListenableWorker { <init>(...); }
-dontwarn org.slf4j.**
