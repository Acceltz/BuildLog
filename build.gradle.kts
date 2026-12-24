plugins {
    id("com.android.application") version "8.10.1"
    id("org.jetbrains.kotlin.android") version "2.1.21"
    id("org.jetbrains.kotlin.plugin.compose") version "2.1.21"
    id("com.google.devtools.ksp") version "2.1.21-2.0.2"
}
base { archivesName.set("app") }
android {
    namespace = "co.buildlog.app"
    compileSdk = 36
    buildToolsVersion = "37.0.0"
    defaultConfig {
        applicationId = "co.buildlog.app"
        minSdk = 26
        targetSdk = 36
        versionCode = 47
        versionName = "0.33.1"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // Solo las bibliotecas nativas de los teléfonos (ARM): el mapa trae una grande por cada tipo de procesador.
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }
    // Llave de publicación: fuera del repo (ruta y clave en ~/.gradle/gradle.properties). Sin ella, release no se firma.
    val ks = providers.gradleProperty("BUILDLOG_KEYSTORE").orNull
    signingConfigs {
        if (ks != null) create("release") {
            storeFile = file(ks)
            storePassword = providers.gradleProperty("BUILDLOG_KEYSTORE_PASSWORD").get()
            keyAlias = providers.gradleProperty("BUILDLOG_KEY_ALIAS").get()
            keyPassword = storePassword
        }
    }
    buildTypes {
        // La de uso real: no depurable (no se pueden sacar sus datos por USB).
        release { if (ks != null) signingConfig = signingConfigs.getByName("release") }
        // La de pruebas: otra app en el teléfono (co.buildlog.app.debug), así las pruebas nunca tocan los datos reales.
        // También x86_64, solo aquí: así corre sin traducir en los teléfonos virtuales del PC (la de uso real sigue solo ARM).
        debug { applicationIdSuffix = ".debug"; resValue("string", "app_name", "BuildLog pruebas"); ndk { abiFilters += "x86_64" } }
    }
    defaultConfig { resValue("string", "app_name", "BuildLog") }
    buildFeatures { compose = true; resValues = true }
    // Los esquemas de Room viajan con el APK de prueba para probar las migraciones.
    sourceSets["androidTest"].assets.srcDir("$projectDir/schemas")
    // Las bibliotecas nativas (el mapa, unos 19 MB) van comprimidas: la actualización que se baja de GitHub pesa ~12 MB menos.
    // Android las descomprime al instalar (solo las del procesador del teléfono), así que en el teléfono ocupa casi lo mismo.
    // BouncyCastle (llega con PdfBox) trae 4 MB de tablas de cifrado que la app no usa (0.33.1).
    packaging { jniLibs { useLegacyPackaging = true }; resources { excludes += "org/bouncycastle/pqc/**" } }
    // Pruebas que congelan lo de hoy: «-Ddorados.actualizar=true» reescribe a propósito los dorados (src/test/resources/dorados).
    // No cambia la app: solo pasa la opción a las pruebas del PC (docs/contexto/09-entorno-y-pruebas.md).
    testOptions {
        unitTests.all {
            it.systemProperty("dorados.actualizar", providers.systemProperty("dorados.actualizar")
                .orElse(providers.gradleProperty("dorados.actualizar")).getOrElse("false"))
            // OfflineAssetsTest lee el estilo, las letras y los íconos del mapa sin internet: si tools/mapas/recortar.py los
            // cambia, las pruebas deben volver a correr.
            it.inputs.dir("src/main/assets/mapa").withPropertyName("mapaSinInternet").optional()
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
ksp { arg("room.schemaLocation", "$projectDir/schemas") }
dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.05.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    // Íconos (Icons.Default…): llegaban solo dentro de material3 1.3; declarados para que no se pierdan al subir el BOM.
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.0")
    implementation("androidx.exifinterface:exifinterface:1.4.1")
    implementation("androidx.room:room-runtime:2.7.1")
    implementation("androidx.room:room-ktx:2.7.1")
    ksp("androidx.room:room-compiler:2.7.1")
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")
    implementation("androidx.work:work-runtime-ktx:2.10.1")
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")
    // Bloqueo de la app con huella o PIN del teléfono.
    implementation("androidx.biometric:biometric:1.1.0")
    implementation("androidx.fragment:fragment-ktx:1.8.6")
    // Cámara propia con marca (CameraX): vista previa, foto, flash, zoom y enfoque.
    implementation("androidx.camera:camera-core:1.4.2")
    implementation("androidx.camera:camera-camera2:1.4.2")
    implementation("androidx.camera:camera-lifecycle:1.4.2")
    implementation("androidx.camera:camera-view:1.4.2")
    // Video de la cámara (de SelloCam): CameraX graba y Media3 Transformer le pega la marca (Apache 2.0).
    implementation("androidx.camera:camera-video:1.4.2")
    implementation("androidx.media3:media3-transformer:1.6.1")
    implementation("androidx.media3:media3-effect:1.6.1")
    implementation("androidx.media3:media3-common:1.6.1")
    // Modo Mapa: MapLibre Native (BSD-2-Clause), con OpenGL (funciona en todos los teléfonos; la de Vulkan no en algunos viejos).
    // El fondo es de OpenFreeMap (datos de OpenStreetMap), sin clave.
    implementation("org.maplibre.gl:android-sdk-opengl:13.8.0")

    // Pruebas en el PC (reglas puras): ./gradlew testDebugUnitTest
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    // El lector de LandXML usa el XmlPullParser de Android; en las pruebas del PC, el mismo kXML (solo pruebas, no va en la app).
    testImplementation("net.sf.kxml:kxml2:2.3.0")
    // Pruebas en el teléfono (PDF real y sincronización con nube falsa). Ver CLAUDE.md: NUNCA connectedAndroidTest.
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.room:room-testing:2.7.1")
}
