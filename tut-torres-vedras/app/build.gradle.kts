/** Repositório público só de distribuição, com o APK, os horários e version.json (ver tools/publish_apk.sh). */
val DIST_URL = "https://raw.githubusercontent.com/nelsonma/tut-modo-rota/main"

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

android {
    namespace = "pt.tut.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "pt.tut.torresvedras"
        minSdk = 26
        targetSdk = 35
        // Versão em gradle.properties (tutVersionCode / tutVersionName): sobe a cada publicação
        versionCode = (project.findProperty("tutVersionCode") as String).toInt()
        versionName = project.findProperty("tutVersionName") as String
        // Onde a app procura versões novas (APK e horários): pasta dist/ publicada no GitHub
        buildConfigField("String", "UPDATE_URL", "\"$DIST_URL/version.json\"")
        // Base de dados partilhada (Supabase). URL e chave pública ("publishable"): podem estar na app;
        // o que cada conta pode fazer é decidido no servidor. Nunca pôr aqui a chave service_role.
        buildConfigField("String", "SUPABASE_URL", "\"https://mvovfrnsyusavxezpfbo.supabase.co\"")
        buildConfigField("String", "SUPABASE_KEY", "\"sb_publishable_RYasrpfli1MRIDXonUFqMw_G0nyMFVN\"")
    }

    // Chave de depuração fixa (não é secreta): assim as atualizações instalam por cima da versão
    // anterior e o progresso do jogo não se perde.
    signingConfigs {
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true; buildConfig = true }
    // Testes de arranque (Robolectric): correm a app numa JVM, sem telemóvel
    testOptions {
        unitTests {
            isIncludeAndroidResources = true; isReturnDefaultValues = true
            all { it.systemProperty("robolectric.dependency.repo.url", "https://maven-central.storage-download.googleapis.com/maven2"); it.maxHeapSize = "2g" }
        }
    }
}

dependencies {
    implementation(project(":core"))
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation("androidx.work:work-runtime-ktx:2.10.0")
    implementation("org.osmdroid:osmdroid-android:6.1.20")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("androidx.test:core-ktx:1.6.1")
    testImplementation("androidx.test.ext:junit-ktx:1.2.1")
    testImplementation("androidx.work:work-testing:2.10.0")
    testImplementation(composeBom)
    testImplementation("androidx.compose.ui:ui-test-junit4")
}
