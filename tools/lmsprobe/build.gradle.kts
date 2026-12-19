plugins {
    id("com.android.application") version "8.13.2"
    id("org.jetbrains.kotlin.android") version "2.3.20"
}

android {
    namespace = "io.github.manig235.lmsprobe"
    compileSdk = 36
    defaultConfig {
        applicationId = "io.github.manig235.lmsprobe"
        minSdk = 26
        targetSdk = 36
        versionCode = 2
        versionName = "2"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    // Android의 org.json은 JVM 단위 시험에서 비어 있다.
    testImplementation("org.json:json:20240303")
}
