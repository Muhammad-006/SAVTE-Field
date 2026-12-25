# kotlinx.serialization, Retrofit, OkHttp, Room and Coil ship their own rules.
# Retrofit reads generic return types of suspend functions at run time.
-keepattributes Signature, InnerClasses, EnclosingMethod, RuntimeVisibleAnnotations, RuntimeVisibleParameterAnnotations, AnnotationDefault
-keep,allowobfuscation,allowshrinking class kotlin.coroutines.Continuation
