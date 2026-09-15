# Keep LiteRT-LM native and JNI bindings
-keep class com.google.ai.edge.litertlm.** { *; }
-keepclassmembers class com.google.ai.edge.litertlm.** { *; }

# Keep Ktor and Coroutines
-keep class io.ktor.** { *; }
-keep class kotlinx.serialization.** { *; }
-keepattributes *Annotation*,InnerClasses,EnclosingMethod,Signature
