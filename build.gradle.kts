// The Kotlin 2.2 plugin asks for error_prone_annotations 2.27.0, which isn't in the local Gradle
// cache; 2.28.0 is (annotations only, nothing runs). Lets the build resolve offline.
buildscript {
    configurations.classpath {
        resolutionStrategy.force("com.google.errorprone:error_prone_annotations:2.28.0")
    }
}
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.multiplatform) apply false
    alias(libs.plugins.compose.multiplatform) apply false
}
