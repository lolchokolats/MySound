# NewPipeExtractor и его зависимости используют рефлексию (Rhino для расшифровки подписи YouTube,
# nanojson, jsoup, prettytime) — оставляем их целиком.
-dontobfuscate
-keep class org.schabi.newpipe.extractor.** { *; }
-keep class org.mozilla.javascript.** { *; }
-keep class org.mozilla.classfile.ClassFileWriter
-keep class com.grack.nanojson.** { *; }
-keep class org.jsoup.** { *; }
-keep class org.ocpsoft.prettytime.** { *; }
-dontwarn org.mozilla.javascript.tools.**
-dontwarn javax.script.**
-dontwarn jdk.dynalink.**
-dontwarn java.beans.**
-dontwarn javax.annotation.**
-dontwarn org.jspecify.annotations.**
-dontwarn com.google.errorprone.annotations.**
