# Phone metadata is loaded by resource path and read through Externalizable classes.
-keep class com.google.i18n.phonenumbers.** implements java.io.Externalizable { *; }
-keepnames class com.google.i18n.phonenumbers.**
-dontwarn com.google.i18n.phonenumbers.**
