import java.io.FileInputStream
import java.util.Properties

// Misma clave de grupo que la app del socio: ver app/build.gradle.kts
val propsClaves = Properties().apply {
    val fichero = rootProject.file("claves.properties")
    if (fichero.exists()) FileInputStream(fichero).use { load(it) }
}
val hayClaveDeGrupo = propsClaves.getProperty("almacen")?.let { rootProject.file(it).exists() } == true

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    kotlin("plugin.serialization") version "2.4.21"
}

/*
 * App del torno: la que usa el gimnasio para leer el pase QR del socio y
 * decidir si pasa. Es una app aparte de la del socio a propósito: el papel del
 * gimnasio no debe estar dentro de la app que lleva el socio en el bolsillo.
 */
android {
    namespace = "es.uma.seguridad.gymit.torno"
    compileSdk = 37

    defaultConfig {
        applicationId = "es.uma.seguridad.gymit.torno"
        minSdk = 30
        targetSdk = 37
        versionCode = 3
        versionName = "3.0-bloque3"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    signingConfigs {
        if (hayClaveDeGrupo) {
            create("publicacion") {
                storeFile = rootProject.file(propsClaves.getProperty("almacen"))
                storePassword = propsClaves.getProperty("clave_almacen")
                keyAlias = propsClaves.getProperty("alias")
                keyPassword = propsClaves.getProperty("clave_alias")
            }
        }
    }

    buildTypes {
        release {
            if (hayClaveDeGrupo) signingConfig = signingConfigs.getByName("publicacion")
            // Sin la revisión de git dentro del APK: el artefacto se reconstruye
            // idéntico desde el código entregado (sin .git), y no depende de si al
            // compilar había cambios sin commit (P3.3 6.2, la réplica)
            vcsInfo { include = false }
            optimization {
                enable = true
            }
        }
    }
    /*
     * AGP mete en el bloque de firma del APK la lista de dependencias cifrada
     * para Google Play. El cifrado es aleatorio en cada compilación, así que el
     * APK nunca saldría idéntico, y no publicamos en Play. Se desactiva.
     */
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

dependencies {
    implementation(project(":comun"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.retrofit)
    implementation(libs.retrofit.kotlinx)
    implementation(libs.okhttp)
    implementation(libs.okhttp.logging)
    implementation(libs.kotlinx.serialization)
    // Lectura del QR: CameraX para la imagen y zxing para descodificarla
    implementation(libs.camerax.camera2)
    implementation(libs.camerax.lifecycle)
    implementation(libs.camerax.view)
    implementation(libs.zxing.core)
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
}
