plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "com.bleperipheral.sim.webui"
    compileSdk {
        version = release(37)
    }
    defaultConfig {
        minSdk = 24
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    sourceSets {
        getByName("main") {
            assets.directories.clear()
            assets.directories.add("src/main/assets/web/dist")
        }
    }
}

tasks.register<Exec>("buildWebUi") {
    group = "build"
    description = "Builds the React/Ant Design web console into the Android assets directory."
    workingDir(layout.projectDirectory.dir("src/main/assets/web"))
    commandLine("npm", "run", "build")
}

dependencies {
    implementation(project(":plugin-host"))
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(libs.junit)
    testImplementation(libs.org.json)
}
