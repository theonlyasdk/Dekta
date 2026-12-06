# kotlinx.serialization: keep the generated serializers and their companions.
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**

-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}

-keep,includedescriptorclasses class app.dekta.**$$serializer { *; }
-keepclassmembers class app.dekta.** {
    *** Companion;
}
-keepclasseswithmembers class app.dekta.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Enum names are serialized as @SerialName values, but R8 keeps them by default;
# these keep the enum valueOf/values entry points stable for serializers.
-keepclassmembers enum app.dekta.** {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}
