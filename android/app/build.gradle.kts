import groovy.json.JsonSlurper

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

val repositoryVersionFile = rootProject.layout.projectDirectory.file("../version.json")
val repositoryVersion = JsonSlurper()
    .parseText(providers.fileContents(repositoryVersionFile).asText.get()) as Map<*, *>
fun repositoryVersionValue(key: String): String =
    repositoryVersion[key]?.toString()?.takeIf(String::isNotBlank)
        ?: error("version.json 缺少 $key")

val appVersion = repositoryVersionValue("version")
val appVersionCode = repositoryVersionValue("versionCode").toInt()
val pluginCoreVersion = repositoryVersionValue("pluginCoreVersion")
val minimumPluginCoreVersion = repositoryVersionValue("minimumPluginCoreVersion")

android {
    namespace = "com.bleperipheral.sim"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.bleperipheral.sim"
        minSdk = 24
        targetSdk = 37
        versionCode = appVersionCode
        versionName = appVersion
        buildConfigField("String", "PLUGIN_CORE_VERSION", "\"$pluginCoreVersion\"")
        buildConfigField(
            "String",
            "MINIMUM_PLUGIN_CORE_VERSION",
            "\"$minimumPluginCoreVersion\"",
        )
    }

    buildTypes {
        release {
            optimization {
                enable = false
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    buildFeatures {
        buildConfig = true
        compose = true
    }
}

dependencies {
    implementation(project(":ble-core"))
    implementation(project(":plugin-host"))
    implementation(project(":webui"))
    implementation(libs.kotlinx.coroutines.android)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
}
