# Release builds are not produced by the acceptance gate (debug only), but keep the rules honest.
# kotlinx.serialization: generated serializers are referenced reflectively by name.
-keepattributes *Annotation*, InnerClasses
-keepclassmembers class **$$serializer { *; }
-keepclasseswithmembers class * { kotlinx.serialization.KSerializer serializer(...); }
