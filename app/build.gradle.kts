plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}




android {
    namespace = "com.zero.babycare"
    compileSdk {
        version = release(36)
    }

    defaultConfig {
        applicationId = "com.zero.babycare"
        minSdk = 24
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"

        // MMKV 2.x 仅提供 64 位库；必须让安装包的 ABI 与启动时依赖保持一致。
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    kotlinOptions {
        jvmTarget = "11"
    }
    buildFeatures {
        viewBinding = true
        dataBinding = true
    }
}

dependencies {
    coreLibraryDesugaring(libs.desugar.jdk.libs)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)

    implementation(libs.androidx.recyclerview)
//    implementation(libs.baserecyclerviewadapterhelper)
    implementation(libs.material)
    implementation(libs.xpopup)
    implementation(libs.fragment.ktx)
    implementation(libs.lifecycle.viewmodel)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.androidx.work.runtime)
    implementation(libs.androidx.transition)
    implementation(libs.androidx.drawerlayout)
    implementation(libs.utilcodex)
    implementation(libs.mmkv.static)
    implementation(libs.gson)
    implementation(project(":babydata"))
    implementation(project(":components"))
    implementation(project(":common"))
    implementation(project(":baby_recyclerview"))
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.room.runtime)
}
