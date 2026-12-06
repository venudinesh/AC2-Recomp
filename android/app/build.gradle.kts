plugins { id("com.android.application") }

android {
    namespace = "ch.plum.ac2recomp"
    compileSdk = 36
    ndkVersion = "28.2.13676358"   // the NDK tools/build_android_so.sh uses; AGP strips libacrecomp.so with it
    buildToolsVersion = "35.0.0"
    defaultConfig {
        applicationId = "ch.plum.ac2recomp"
        minSdk = 29
        targetSdk = 35
        versionCode = 23
        versionName = "0.4.9"
        ndk { abiFilters += "arm64-v8a" }
    }
    // libacrecomp.so (runtime + lifted game code) is prebuilt locally with the
    // NDK from the user's own AssassinsCreedIIGame.exe; see port/RECOMP_STATUS.md.
    packaging {
        jniLibs {
            useLegacyPackaging = true
            keepDebugSymbols += "**/libvulkan_turnip.so"
        }
    }
    buildTypes {
        getByName("debug") { isDebuggable = true }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
