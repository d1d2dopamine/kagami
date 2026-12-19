# Keep WorkManager worker instantiated by class name
-keep class dev.kagami.telemetry.worker.TelemetrySyncWorker { *; }

# Keep kotlinx.serialization serializers
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class dev.kagami.telemetry.**$$serializer { *; }
-keepclassmembers class dev.kagami.telemetry.** {
    *** Companion;
}
-keepclasseswithmembers class dev.kagami.telemetry.** {
    kotlinx.serialization.KSerializer serializer(...);
}
