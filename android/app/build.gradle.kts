import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Firma: keystore.properties (no se sube a git). Sin él, release se firma con la clave debug.
val keystoreProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

android {
    namespace = "dev.shifter.mobile"
    compileSdk = 35

    defaultConfig {
        applicationId = "dev.shifter.mobile"
        minSdk = 24 // Android 7: cubre móviles de gama baja antiguos
        targetSdk = 35
        versionCode = 65
        versionName = "1.57"
    }

    // Dos APK del mismo código: la completa de siempre y una «receptora», solo para mirar el plan.
    flavorDimensions += "tipo"
    productFlavors {
        create("completa") {
            dimension = "tipo"
            isDefault = true
            resValue("string", "app_name", "Shifter")
            buildConfigField("boolean", "SOLO_RECEPTOR", "false")
        }
        create("receptora") {
            dimension = "tipo"
            // Mismo paquete que la completa a propósito (1.51): así la receptora se instala ENCIMA
            // como una actualización normal, el móvil conserva su plan y pierde el lápiz para
            // siempre. Como contrapartida, ya no se pueden tener las dos a la vez en un móvil.
            versionNameSuffix = "-receptora"
            resValue("string", "app_name", "Shifter")
            buildConfigField("boolean", "SOLO_RECEPTOR", "true")
        }
    }

    signingConfigs {
        if (keystoreProps.isNotEmpty()) {
            create("release") {
                storeFile = rootProject.file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        isCoreLibraryDesugaringEnabled = true // java.time en Android 7
    }
    kotlinOptions {
        jvmTarget = "17"
        freeCompilerArgs += "-opt-in=androidx.compose.material3.ExperimentalMaterial3Api"
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    packaging { resources.excludes += "/META-INF/{AL2.0,LGPL2.1}" }
}

dependencies {
    val bom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(bom)
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.3")
    debugImplementation("androidx.compose.ui:ui-tooling")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303") // org.json real en tests JVM (en Android viene con el sistema)
}
