import groovy.json.JsonSlurper
import java.util.Properties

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

val releaseSigningKeys = listOf("storeFile", "storePassword", "keyAlias", "keyPassword")
val releaseSigningProperties = providers.fileContents(
    rootProject.layout.projectDirectory.file("keystore.properties"),
).asText.orNull?.let { contents ->
    Properties().apply { load(contents.reader()) }
}
val missingReleaseSigningKeys = releaseSigningProperties?.let { properties ->
    releaseSigningKeys.filter { properties.getProperty(it).isNullOrBlank() }
}.orEmpty()
require(missingReleaseSigningKeys.isEmpty()) {
    "android/keystore.properties 缺少：${missingReleaseSigningKeys.joinToString()}"
}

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

    signingConfigs {
        releaseSigningProperties?.let { properties ->
            create("release") {
                val storeFileValue = properties.getProperty("storeFile")
                storeFile = rootProject.file(storeFileValue).also { file ->
                    require(file.isFile) { "签名 keystore 不存在：$storeFileValue" }
                }
                storePassword = properties.getProperty("storePassword")
                keyAlias = properties.getProperty("keyAlias")
                keyPassword = properties.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            signingConfig = releaseSigningProperties?.let { signingConfigs.getByName("release") }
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
    testImplementation(libs.junit)
}
