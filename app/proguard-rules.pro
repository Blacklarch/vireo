# SPDX-License-Identifier: GPL-3.0-only
# R8 rules for release builds.

# The JNI functions in native/jni.c are looked up by class and method name.
-keep class org.blacklarch.vireo.NativeTerminal {
    native <methods>;
}

# JSch loads its ciphers, key exchanges and signature algorithms by class name from its
# configuration, so its classes must keep their names.
-keep class com.jcraft.jsch.** { *; }

# Optional JSch integrations that Vireo does not ship.
-dontwarn com.sun.jna.**
-dontwarn org.apache.logging.log4j.**
-dontwarn org.bouncycastle.**
-dontwarn org.ietf.jgss.**
-dontwarn org.newsclub.net.unix.**
-dontwarn org.slf4j.**
-dontwarn javax.annotation.**

# Keep line numbers for readable crash stacks; the source file name is not needed.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
