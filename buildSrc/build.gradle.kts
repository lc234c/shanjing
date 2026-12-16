plugins {
    `kotlin-dsl`
}

repositories {
    maven("https://maven.aliyun.com/repository/gradle-plugin")
    maven("https://mirrors.tencent.com/nexus/repository/maven-public/")
    maven("https://dl.google.com/dl/android/maven2")
    mavenCentral()
    google()
}

dependencies {
    compileOnly("com.android.tools.build:gradle-api:${libs.versions.agp.get()}")
    implementation(libs.ktor.client.core)
    implementation(libs.ktor.client.okhttp)
}
