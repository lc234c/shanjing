import com.android.build.api.dsl.ApplicationExtension
import com.android.build.api.dsl.KotlinMultiplatformAndroidLibraryTarget
import com.android.build.api.dsl.LibraryExtension
import com.android.build.gradle.AppPlugin
import com.android.build.gradle.LibraryPlugin
import li.gkd.gradle.gitInfo
import org.jetbrains.kotlin.compose.compiler.gradle.ComposeCompilerGradlePluginExtension
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension
import org.jetbrains.kotlin.gradle.targets.js.nodejs.NodeJsEnvSpec
import org.jetbrains.kotlin.gradle.targets.js.nodejs.NodeJsPlugin
import org.jetbrains.kotlin.gradle.tasks.KotlinCompilationTask
import org.jetbrains.kotlin.gradle.tasks.KotlinJvmCompile

plugins {
    alias(libs.plugins.cmp) apply false
    alias(libs.plugins.google.ksp) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.android.kotlin.multiplatform.library) apply false
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.androidx.room) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.kotlin.multiplatform) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.littlerobots.version)
}

extra["gkdVersionName"] = "1.8.2i"

extra["gkdVersionCode"] = 93

object Cfg {
    val compileSdk
        get() = 37

    val buildToolsVersion
        get() = "37.0.0"

    val minSdk
        get() = 26

    val targetSdk
        get() = compileSdk

    val sourceVersion = JavaVersion.VERSION_11
    val targetVersion
        get() = sourceVersion

    val kotlinTargetVersion
        get() = JvmTarget.fromTarget(targetVersion.majorVersion)

    // 统一应用于所有子项目；未依赖对应库的模块允许出现 unresolved opt-in marker 警告。
    // 只包含任何模块都能解析的标记。Compose / 协程 / 序列化的 opt-in 见 fullKotlinCompilerArgs。
    val baseKotlinCompilerArgs =
        listOf(
            "-opt-in=kotlin.contracts.ExperimentalContracts",
            "-Xexpect-actual-classes",
        )

    // 给真正依赖 Compose、协程、序列化的模块用。对没有这些依赖的模块应用会产生
    // "opt-in requirement marker is unresolved" 警告（gkd-selector / gkd-db 就是这样）。
    val fullKotlinCompilerArgs =
        baseKotlinCompilerArgs +
            listOf(
                "-opt-in=kotlinx.coroutines.FlowPreview",
                "-opt-in=kotlinx.coroutines.ExperimentalCoroutinesApi",
                "-opt-in=kotlinx.serialization.ExperimentalSerializationApi",
                "-opt-in=androidx.compose.material3.ExperimentalMaterial3Api",
                "-opt-in=androidx.compose.foundation.ExperimentalFoundationApi",
                "-opt-in=androidx.compose.ui.ExperimentalComposeUiApi",
                "-opt-in=androidx.compose.foundation.layout.ExperimentalLayoutApi",
            )
}

val androidKmpLibraryPluginId = libs.plugins.android.kotlin.multiplatform.library.get().pluginId
val composeCompilerPluginId = libs.plugins.kotlin.compose.get().pluginId

allprojects {
    plugins.withType<NodeJsPlugin> {
        extensions.configure<NodeJsEnvSpec> {
            download.set(false)
        }
    }
}

subprojects {
    plugins.withId(composeCompilerPluginId) {
        extensions.configure<ComposeCompilerGradlePluginExtension> {
            if (providers.gradleProperty("composeReports").isPresent) {
                reportsDestination.set(layout.buildDirectory.dir("compose_compiler"))
            }
            stabilityConfigurationFiles.add(
                rootProject.layout.projectDirectory.file("stability_config.conf"),
            )
        }
    }
    val needsFullOptIn = name == "gkd-app" || name == "gkd-android"
    tasks.withType<KotlinCompilationTask<*>>().configureEach {
        compilerOptions {
            freeCompilerArgs.addAll(
                if (needsFullOptIn) Cfg.fullKotlinCompilerArgs else Cfg.baseKotlinCompilerArgs,
            )
        }
    }
    tasks.withType<KotlinJvmCompile>().configureEach {
        compilerOptions {
            jvmTarget.set(Cfg.kotlinTargetVersion)
        }
    }
    plugins.withType<AppPlugin> {
        extensions.getByType(ApplicationExtension::class.java).apply {
            compileSdk = Cfg.compileSdk
            buildToolsVersion = Cfg.buildToolsVersion
            defaultConfig {
                minSdk = Cfg.minSdk
                targetSdk = Cfg.targetSdk
            }
            compileOptions {
                sourceCompatibility = Cfg.sourceVersion
                targetCompatibility = Cfg.targetVersion
            }
        }
    }
    plugins.withType<LibraryPlugin> {
        extensions.getByType(LibraryExtension::class.java).apply {
            compileSdk = Cfg.compileSdk
            buildToolsVersion = Cfg.buildToolsVersion
            defaultConfig {
                minSdk = Cfg.minSdk
            }
            compileOptions {
                sourceCompatibility = Cfg.sourceVersion
                targetCompatibility = Cfg.targetVersion
            }
        }
    }
    plugins.withId(androidKmpLibraryPluginId) {
        extensions
            .getByType(KotlinMultiplatformExtension::class.java)
            .targets
            .withType(
                KotlinMultiplatformAndroidLibraryTarget::class.java,
            )
            .configureEach {
                compileSdk = Cfg.compileSdk
                buildToolsVersion = Cfg.buildToolsVersion
                minSdk = Cfg.minSdk
            }
    }
}
