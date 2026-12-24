import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.kalprix.perfectshot.video"
    compileSdk = 37
    defaultConfig { minSdk = 26 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }

dependencies {
    val camerax = "1.8.0-alpha01"
    api("androidx.camera:camera-video:$camerax")
    implementation("androidx.camera:camera-core:$camerax")
    implementation("androidx.core:core-ktx:1.17.0")
    api(project(":audio"))
    api(project(":settings"))

    testImplementation("junit:junit:4.13.2")
}
