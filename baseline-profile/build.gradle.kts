plugins {
    alias(libs.plugins.android.test)
    alias(libs.plugins.androidx.baselineprofile)
}

android {
    namespace = "com.trama.trama.baselineprofile"
    compileSdk {
        version = release(36) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        // BaselineProfileRule.collect() sin root necesita API 33+; el dispositivo real usado
        // para perfilar (Google TV Streamer) es API 34, muy por encima. 28 es el mínimo que
        // acepta el propio módulo com.android.test.
        minSdk = 28
        targetSdk = 36

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // Módulo objetivo cuyo arranque/reproducción se perfila.
    targetProjectPath = ":mobile"

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

// Perfilamos sobre el dispositivo real conectado (el mismo Google TV Streamer donde se reprodujo
// el bug de arranque en frío), no sobre un emulador Gradle Managed Device: es el hardware/forma
// real del problema (decoder por hardware MediaTek, red del panel IPTV, etc.).
baselineProfile {
    useConnectedDevices = true
}

dependencies {
    implementation(libs.androidx.benchmark.macro.junit4)
    implementation(libs.androidx.junit)
    implementation(libs.androidx.espresso.core)
    // NO depender de :mobile: un primer intento con implementation(project(":mobile")) para
    // reutilizar PlayerIntent.create(...) arrastraba al manifest del módulo de test los
    // <meta-data> de androidx.startup de las dependencias de :mobile (WorkManager, etc.) --
    // AppInitializer.discoverAndInitialize() intentaba entonces leer un recurso de :mobile
    // que no existe en la tabla de recursos, aislada, del APK de test, y el proceso de test
    // crasheaba en el arranque (antes de ejecutar un solo test). BaselineProfileGenerator
    // construye el Intent a mano en su lugar (claves duplicadas de PlayerIntent, documentado
    // ahí para mantenerlas sincronizadas).
}
