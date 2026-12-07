import java.io.FileInputStream
import java.util.Properties

/*
 * Firma del artefacto publicado (P3.3, paso 1 y apartado 6.1).
 *
 * La clave del grupo vive en claves-grupo.jks y su contraseña en
 * claves.properties, los dos en la raíz del proyecto y los dos fuera de git
 * (.gitignore). Quien clone el repositorio puede construir la variante de
 * publicación igualmente: sale sin firmar, y es lo correcto, porque la clave no
 * está y no debe estar. La custodia se explica en docs/DISENO_SEGURIDAD.md, 4.1.
 */
val propsClaves = Properties().apply {
    val fichero = rootProject.file("claves.properties")
    if (fichero.exists()) FileInputStream(fichero).use { load(it) }
}
val hayClaveDeGrupo = propsClaves.getProperty("almacen")?.let { rootProject.file(it).exists() } == true

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    // KSP 2.3+ ya no lleva el número de Kotlin delante: es compatible con Kotlin 2.4.21
    id("com.google.devtools.ksp") version "2.3.12"
    kotlin("plugin.serialization") version "2.4.21"
}

android {
    namespace = "es.uma.seguridad.gymit"
    compileSdk = 37

    defaultConfig {
        applicationId = "es.uma.seguridad.gymit"
        minSdk = 30
        targetSdk = 37
        versionCode = 3
        versionName = "3.0-bloque3"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildFeatures {
        compose = true
        // BuildConfig.DEBUG: los registros y el interceptor de red sólo existen en depuración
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
            // R8 sobre TODA la aplicación, no sólo sobre las librerías (sin packageScope).
            // Las reglas propias, cada una con su motivo, están en src/main/keepRules/.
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
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)
    implementation(libs.retrofit)
    implementation(libs.retrofit.kotlinx)
    implementation(libs.okhttp.logging)
    implementation(libs.kotlinx.serialization)
    implementation(libs.lifecycle.viewmodel.compose)
    // Saber cuándo la app entera pasa a segundo plano (bloqueo de la sesión)
    implementation(libs.lifecycle.process)
    implementation(libs.navigation.compose)
    implementation(libs.androidx.compose.material.icons.extended)
    // Generación del código QR del pase
    implementation(libs.zxing.core)
    // Cámara frontal para el selfie del alta
    implementation(libs.camerax.camera2)
    implementation(libs.camerax.lifecycle)
    implementation(libs.camerax.view)
    // Huella: abre la sesión cifrada y desbloquea la clave que firma el pase
    implementation(libs.biometric)
    implementation(libs.fragment.ktx)
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
