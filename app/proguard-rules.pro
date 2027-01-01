# Televizio Release R8 / ProGuard rules
# Room, Media3, OkHttp, Coil, and Firebase ship their own consumer ProGuard rules.
# SyncPayload uses org.json directly (no reflection-based JSON serializers).
# The dynamic recaptcha_site_key lookup is protected by res/raw/keep.xml.

# Preserve source file names and line numbers for readable crash stack traces.
-keepattributes SourceFile,LineNumberTable
