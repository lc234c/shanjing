pluginManagement {
    repositories {
        exclusiveContent {
            forRepository { mavenLocal() }
            filter { includeVersionByRegex(".*", ".*", ".*-SNAPSHOT") }
        }
        maven("https://mirrors.tencent.com/nexus/repository/maven-public/")
        maven("https://dl.google.com/dl/android/maven2") {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        maven("https://maven.aliyun.com/repository/gradle-plugin")
        maven("https://jitpack.io")
    }
}

// 构建机已自带 JDK 17，无需 foojay 自动下载工具链（该插件依赖的公网地址在受限网络下不可达）

rootProject.name = "gkd"

include(
    ":gkd-android",
    ":gkd-a11y-fixture",
    ":gkd-aidl",
    ":gkd-app",
    ":gkd-db",
    ":gkd-hidden-api",
    ":gkd-selector",
)

dependencyResolutionManagement {
    repositories {
        exclusiveContent {
            forRepository { mavenLocal() }
            filter { includeVersionByRegex(".*", ".*", ".*-SNAPSHOT") }
        }
        maven("https://mirrors.tencent.com/nexus/repository/maven-public/")
        maven("https://dl.google.com/dl/android/maven2") {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        maven("https://jitpack.io")
        mavenCentral()
    }
}
