import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Pure Kotlin: rules that can be read, run and tested without Android.
plugins {
    alias(libs.plugins.kotlin.jvm)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}
kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }

dependencies {
    api(libs.coroutines.core)
    testImplementation(libs.junit)
}
