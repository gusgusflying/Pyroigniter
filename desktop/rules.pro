# MP3 support is found through META-INF/services at runtime: keep the decoders intact.
# Used by: ./gradlew packageReleaseUberJarForCurrentOS  (small single-OS jar, ~24 MB)
-keep class javazoom.** { *; }
-keep class org.tritonus.** { *; }
-dontwarn javazoom.**
-dontwarn org.tritonus.**
# USB serial to the PyroLink: jSerialComm loads its native library and calls back by name.
-keep class com.fazecast.jSerialComm.** { *; }
-dontwarn com.fazecast.jSerialComm.**
