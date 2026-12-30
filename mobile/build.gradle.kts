import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.ksp)
    alias(libs.plugins.androidx.baselineprofile)
}

// Firma de RELEASE: las credenciales viven en `keystore.properties` (raíz del proyecto, fuera de
// git) con las claves storeFile / storePassword / keyAlias / keyPassword. Si el fichero no existe
// (clon limpio, CI), el release se genera sin firmar en vez de romper la configuración de Gradle.
val keystoreProperties = Properties().apply {
    val file = rootProject.file("keystore.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}
val hasReleaseKeystore = keystoreProperties.getProperty("storeFile") != null

// Logs en RELEASE: propiedad `tramaLogs` (gradle.properties, o `-PtramaLogs=true` puntual).
// false = producción: ni la app ni sus librerías escriben en Logcat (ver proguard-strip-logs.pro).
// true  = beta diagnosticable: se conservan avisos y errores (w/e); d/i se eliminan siempre en
//         release por rendimiento (regla C1 de proguard-rules.pro). Debug siempre registra todo.
val logsInRelease = (findProperty("tramaLogs") as String?)?.toBoolean() ?: false

android {
    namespace = "com.trama.trama"
    compileSdk {
        version = release(36) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        applicationId = "com.trama.trama"
        minSdk = 26
        targetSdk = 36
        versionCode = 2
        versionName = "0.1.1"

        // Función beta del registro de destinos (split VPN del router): interruptor en Opciones,
        // registro y módulo de la copia de seguridad. De momento activa también en release (uso
        // personal); ponerlo a false antes del lanzamiento y desaparece de la app entera.
        buildConfigField("boolean", "SPLIT_VPN_AVAILABLE", "true")

        // De dónde salen los datos de fuera de la lista del usuario; la variante demo los cambia.
        buildConfigField("String", "SPORTS_BASE_URL", "\"https://raw.githubusercontent.com/pepelecho/play-arena-api/main\"")
        buildConfigField("String", "TMDB_BASE_URL", "\"https://gist.githubusercontent.com/pepelecho/ca9cd6d68f5443503734e451cd857915/raw\"")
        buildConfigField("String", "TMDB_POSTER_BASE_URL", "\"https://image.tmdb.org/t/p/w500\"")

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (hasReleaseKeystore) {
            create("release") {
                storeFile = rootProject.file(keystoreProperties.getProperty("storeFile"))
                storePassword = keystoreProperties.getProperty("storePassword")
                keyAlias = keystoreProperties.getProperty("keyAlias")
                keyPassword = keystoreProperties.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            buildConfigField("boolean", "LOGS_ENABLED", "true")
            // Misma firma que release: permite actualizar la beta instalada (adb install -r o
            // Run de Android Studio) sin desinstalar ni perder datos. Sin keystore.properties
            // (clon limpio, CI) se mantiene la clave debug por defecto.
            if (hasReleaseKeystore) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
        release {
            if (hasReleaseKeystore) {
                signingConfig = signingConfigs.getByName("release")
            }
            buildConfigField("boolean", "LOGS_ENABLED", logsInRelease.toString())
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            if (!logsInRelease) {
                proguardFile("proguard-strip-logs.pro")
            }
        }
        // Para capturas y pruebas: se instala junto a la app normal, con sus propios datos, y lee
        // deportes y destacados inventados de tools/demo-server (adb reverse tcp:8095 tcp:8095).
        create("demo") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".demo"
            matchingFallbacks += "debug"
            buildConfigField("String", "SPORTS_BASE_URL", "\"http://127.0.0.1:8095/sports\"")
            buildConfigField("String", "TMDB_BASE_URL", "\"http://127.0.0.1:8095/tmdb\"")
            buildConfigField("String", "TMDB_POSTER_BASE_URL", "\"http://127.0.0.1:8095/img\"")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    buildFeatures {
        viewBinding = true
        buildConfig = true
    }

    testOptions {
        // Tests JVM puros (sin Robolectric): sin esto, android.util.Log lanza "not mocked" en
        // cualquier ruta que registre un log (p. ej. CacheManagerTest ejerciendo la evicción).
        unitTests.isReturnDefaultValues = true
        // Reestructuración de la guía (Etapa 0): los tests de Room (ingesta EPG por staging,
        // swap atómico, concurrencia, retención) corren con Robolectric y necesitan recursos.
        // Los tests JVM puros anteriores no se ven afectados (no usan @RunWith(RobolectricTestRunner)).
        unitTests.isIncludeAndroidResources = true
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
            pickFirsts += listOf("**/libc++_shared.so")
        }
    }

    // No se elimina ninguna ABI: las 4 se siguen compilando y quedan disponibles en el
    // proyecto. `bundle.abi.enableSplit = true` (ya era el valor por defecto de AGP, se deja
    // explícito para que no dependa de un default que podría cambiar) hace que el .aab entregue
    // a Play Store la información necesaria para que sirva a cada dispositivo solo su ABI, en
    // vez de las 4 juntas.
    //
    // No se usa `splits.abi`: combinado con `isShrinkResources = true` rompe `bundleRelease`
    // (AGP genera un `shrunk-resources` por ABI y `buildReleasePreBundle` exige que haya solo
    // uno — confirmado en build limpio, es un conflicto real de AGP, no de caché:
    // https://issuetracker.google.com/402800800). Para obtener APKs reales por ABI se extraen
    // del .aab ya construido con `bundletool`, que es además más fiel a lo que reparte Play
    // Store que un mecanismo de splits independiente.
    bundle {
        abi {
            enableSplit = true
        }
        // La app permite elegir cualquiera de los 6 idiomas soportados desde dentro (AppLocale +
        // AppCompatDelegate.setApplicationLocales), sin depender del idioma del sistema. Con el
        // split de idioma por defecto, Play Store solo entrega los recursos del/los idioma(s) del
        // dispositivo — si el usuario elige en la app un idioma que no estaba entre esos, faltarían
        // sus strings. Los recursos de texto son minúsculos frente al peso real de la app (las
        // librerías nativas), así que no compensa el riesgo: se incluyen siempre los 6.
        language {
            enableSplit = false
        }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.annotation)
    implementation(libs.androidx.appcompat)
    implementation(libs.material)
    implementation(libs.androidx.activity)
    implementation(libs.androidx.constraintlayout)

    //Room
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    implementation(libs.androidx.datastore.core)

    ksp(libs.androidx.room.compiler)
    // Reestructuración de la guía (Etapa 0): la base de datos de pruebas (EpgTestDatabase, solo
    // entidades EPG) vive en src/test y necesita el procesador de Room también ahí.
    kspTest(libs.androidx.room.compiler)

    implementation(libs.androidx.lifecycle.livedata.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.ktx)
    implementation(libs.androidx.lifecycle.process)

    implementation(libs.androidx.datastore.preferences)

    //Splash screen
    implementation(libs.androidx.core.splashscreen)

    implementation(libs.okhttp)
    implementation(libs.glide)
    ksp(libs.glide.ksp)
    implementation(libs.androidx.recyclerview)
    implementation(libs.androidx.documentfile)
    implementation(libs.androidx.cardview)
    implementation(libs.androidx.fragment.ktx)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.libvlc.all)

    // Motor de reproducción nuevo (Media3 + FFmpeg), en paralelo a libvlc-all — ver player/iptv/.
    // NO sustituye ni modifica LibVLC; se elige desde AppConfig.playerEngineType (PlayerEngineType).
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.exoplayer.hls)
    implementation(libs.media3.exoplayer.dash)
    implementation(libs.media3.datasource.okhttp)
    // Extractor Matroska vendorizado (player/iptv/mkv, Java): usa Guava (Preconditions) y las
    // anotaciones del Checker Framework igual que el código original de Media3.
    implementation(libs.guava)
    compileOnly(libs.checkerframework.qual)
    implementation(libs.media3.ui)
    implementation(libs.media3.common)
    // Decoder de AUDIO por FFmpeg de Media3 (extensión oficial vendorizada del tag 1.11.0).
    // Solo entra si MediaCodec no soporta el formato — ver player/iptv/decoder/IptvRenderersFactory.
    implementation(project(":media3-ffmpeg"))

    // FFmpeg mínimo propio para la GRABACIÓN (remux `-c copy` a MPEG-TS + probe de duración),
    // sustituto de ffmpeg-kit (retirado). libtramaffmpeg.so (~1 MB/ABI, FFmpeg n9.0.1 ESTÁTICO,
    // cero códec/red). Ver ffmpegmin/ y .github/workflows/build-ffmpeg-min.yml.
    implementation(project(":ffmpegmin"))

    implementation(libs.smbj)
    implementation(libs.smbj.dcerpc)
    // Investigación arranque en frío: aplica en runtime el Baseline Profile generado por
    // :baseline-profile -- necesario porque Trama no se distribuye por Play Store (el "cloud
    // profile" de Play solo cubre esa vía); sin esta librería el perfil embebido en el release
    // no se llegaría a compilar AOT en instalaciones sideloaded.
    implementation(libs.androidx.profileinstaller)
    // Genera mobile/src/release/generated/baselineProfiles/baseline-prof.txt a partir de las CUJ
    // de BaselineProfileGenerator (ver ese fichero) -- no añade código de producción.
    baselineProfile(project(":baseline-profile"))
    testImplementation(libs.junit)
    testImplementation(libs.json)
    // Reestructuración de la guía (Etapa 0): Room en memoria en JVM para los tests de la ingesta
    // EPG (staging/swap/concurrencia) -- sin esto solo podrían ser instrumentados.
    testImplementation(libs.robolectric)
    // Reestructuración de la guía (Etapa 2): tests deterministas del núcleo de la guía nueva.
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
}