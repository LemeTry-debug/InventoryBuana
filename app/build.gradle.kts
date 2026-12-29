plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.google.gms.google.services)
}

import java.util.Properties

val secretsProperties = Properties()
val secretsFile = rootProject.file("secrets.properties")
if (secretsFile.exists()) {
    secretsFile.inputStream().use { secretsProperties.load(it) }
}
val superUserEmails = secretsProperties.getProperty(
    "SUPER_USER_EMAILS",
    "superuser@example.com,direktur@example.com",
)

android {
    namespace = "com.thelight.inventorybuanaapp"
    
    // 1. SDK Target & Compile: Menggunakan API 37 untuk mendukung fitur Android terbaru
    compileSdk = 37

    defaultConfig {
        applicationId = "com.thelight.inventorybuanaapp"
        minSdk = 24 // Aplikasi mendukung minimal Android 7.0 (Nougat)
        targetSdk = 37
        versionCode = 3
        versionName = "1.2"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField(
            "String",
            "SUPER_USER_EMAILS",
            "\"${superUserEmails.replace("\"", "\\\"")}\"",
        )
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    
    // 2. ViewBinding & BuildConfig: Diaktifkan agar pemanggilan ID layout di Kotlin dan BuildConfig aman dan efisien
    buildFeatures {
        viewBinding = true
        buildConfig = true
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }
}

dependencies {
    // 3. Core Libraries: Komponen dasar Android Jetpack (AppCompat, Activity-KTX, dll)
    implementation(libs.androidx.activity.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.constraintlayout)
    implementation(libs.androidx.core.ktx)

    // 4. Identity & Auth: Library untuk menangani Login dan Keamanan Kredensial
    implementation(libs.androidx.credentials)
    implementation(libs.androidx.credentials.play.services.auth)
    implementation(libs.googleid)

    // 5. UI Components: Material Design Components (FAB, CardView, BottomNav)
    implementation(libs.material)
    
    // 6. Image Loading: Glide digunakan untuk memproses dan menampilkan gambar dari cloud secara efisien
    implementation(libs.glide)

    // 7. Splash Screen API: Mendukung transisi pembuka aplikasi yang mulus
    implementation(libs.androidx.core.splashscreen)

    // 8. Firebase Ecosystem (BOM): Mengelola versi library Firebase secara otomatis (Auth, Firestore, Storage)
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.analytics)
    implementation(libs.firebase.auth)
    implementation(libs.firebase.firestore)
    implementation(libs.firebase.storage)
    implementation(libs.firebase.functions)

    // 9. Lottie & Cloudinary: Animasi JSON dan Integrasi penyimpanan gambar di Cloudinary
    implementation(libs.lottie)
    implementation(libs.cloudinary.android)

    // 10. WorkManager: Digunakan untuk tugas background yang handal (seperti upload gambar saat offline)
    implementation(libs.androidx.work.runtime.ktx)

    // Testing Dependencies
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
}
