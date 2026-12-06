# Copyright (C) 2026 The Avatartype authors. All rights reserved.
#
# Keep rules for apps that use lib:native (applied when the app is minified).
# The native LatinIME engine registers its methods on these classes by name in JNI_OnLoad
# (RegisterNatives) and reads WordInputEventForPersonalization fields by name, so none of
# them may be renamed or removed.
-keep class com.android.inputmethod.** { *; }
-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}
