plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

android {
    namespace = "com.drivelift.app"
    compileSdk = 35

    val buildStamp = providers.gradleProperty("buildStamp").orNull?.trim().orEmpty()

    defaultConfig {
        applicationId = "com.drivelift.app"
        minSdk = 30
        targetSdk = 35
        versionCode = 120
        versionName = "1.0.0-preview.128"
        buildConfigField(
            "String",
            "BUILD_STAMP",
            "\"${buildStamp.replace("\\", "\\\\").replace("\"", "\\\"")}\"",
        )
    }

    signingConfigs {
        // Shared debug key, committed on purpose, for test builds only. It is public, so no
        // build that goes on a phone may be signed with it.
        getByName("debug") {
            storeFile = rootProject.file("keystore/debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("debug")
        }
        // Not debuggable, and deliberately unsigned here: the release key is private. CircleCI's
        // android-sign-release job signs the tested APK with it, outside Gradle.
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += setOf(
                "META-INF/INDEX.LIST",
                "META-INF/io.netty.versions.properties",
                "META-INF/AL2.0",
                "META-INF/LGPL2.1",
            )
        }
    }

    testOptions {
        unitTests {
            // Robolectric renders the real screens for the screenshot tests.
            isIncludeAndroidResources = true
            all {
                it.maxHeapSize = "1536m"
                // Robolectric's native graphics keep memory outside the heap that only a new test
                // process gives back; one process for all 169 classes reached the large CI
                // executor's 8 GB and was killed (exit 137). A fresh process every 40 classes keeps
                // the peak well under it.
                it.setForkEvery(40L)
                // Each test is named in the CI log as it starts and ends, with full failures, so a
                // test that stalls until the job times out (no report is uploaded then) can still
                // be identified and a failed check explained.
                it.testLogging {
                    events("started", "passed", "failed", "skipped")
                    exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
                }
                // Images are written only when asked for: ./gradlew testDebugUnitTest -PrecordScreenshots
                if (project.hasProperty("recordScreenshots")) {
                    it.systemProperty("roborazzi.test.record", "true")
                    // Declare the images as task output so a build-cache hit restores them. Without
                    // this, a PR that changes no app code reuses cached test results and writes
                    // 0 of the expected screenshots, failing "Require every screenshot".
                    it.outputs.dir(layout.buildDirectory.dir("outputs/screenshots"))
                        .withPropertyName("roborazziScreenshots")
                }
                // Allow NetworkCallTripwire's SecurityManager boundary on JDK 18+ (default on JDK 17).
                it.systemProperty("java.security.manager", "allow")
                // Network-call tripwire: ./gradlew testDebugUnitTest -PnetworkTripwire
                if (project.hasProperty("networkTripwire")) {
                    val tripwireReport = layout.buildDirectory
                        .file("reports/jarvis-network-tripwire-violations.txt")
                        .get()
                        .asFile
                    it.systemProperty("jarvis.network.tripwire", "true")
                    it.systemProperty("jarvis.network.tripwire.report", tripwireReport.absolutePath)
                    it.systemProperty("http.proxyHost", "127.0.0.1")
                    it.systemProperty("http.proxyPort", "1")
                    it.systemProperty("https.proxyHost", "127.0.0.1")
                    it.systemProperty("https.proxyPort", "1")
                    it.systemProperty("http.nonProxyHosts", "localhost|127.0.0.1|[::1]")
                    it.doFirst {
                        tripwireReport.parentFile.mkdirs()
                        tripwireReport.delete()
                    }
                    it.doLast {
                        if (tripwireReport.exists()) {
                            val violations = tripwireReport.readText().trim()
                            if (violations.isNotEmpty()) {
                                throw org.gradle.api.GradleException(
                                    "NetworkCallTripwire detected real network call(s):\n$violations",
                                )
                            }
                        }
                    }
                }
                it.useJUnitPlatform()
            }
        }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    implementation("androidx.core:core-ktx:1.15.0")
    // Sign-in web views: page helpers before the page's scripts, and no header naming the app.
    implementation("androidx.webkit:webkit:1.12.1")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.fragment:fragment-ktx:1.8.5")
    implementation("androidx.biometric:biometric:1.1.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")

    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")

    implementation("androidx.work:work-runtime-ktx:2.10.0")

    implementation("com.google.android.gms:play-services-auth:21.3.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.9.0")

    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("io.coil-kt:coil-video:2.7.0")

    // Encrypted vault: streaming AES-256-GCM (pinned; new dependency for the vault).
    implementation("com.google.crypto.tink:tink-android:1.15.0")
    implementation("androidx.media3:media3-exoplayer:1.8.0")
    implementation("androidx.media3:media3-datasource-okhttp:1.8.0")
    // The video player's media session: background audio, headset buttons, picture-in-picture.
    implementation("androidx.media3:media3-session:1.8.0")
    // Clips cut from a video on this phone (Pro > Editing > Save a clip).
    implementation("androidx.media3:media3-transformer:1.8.0")

    implementation("io.ktor:ktor-server-core:3.0.3")
    implementation("io.ktor:ktor-server-cio:3.0.3")
    implementation("io.ktor:ktor-server-partial-content:3.0.3")
    implementation("io.ktor:ktor-server-auto-head-response:3.0.3")
    implementation("io.ktor:ktor-server-websockets:3.0.3")
    implementation("com.google.zxing:core:3.5.3")
    implementation("androidx.documentfile:documentfile:1.0.1")
    // Google Photos picker: Google's picking page opens in a Chrome tab over DriveLift.
    implementation("androidx.browser:browser:1.8.0")

    // On-Device Intelligence: bundled ML Kit Latin OCR, Tesseract (Arabic + Urdu, standard
    // non-OpenMP build) and PdfBox for digital PDF text layers. All run offline on the phone.
    implementation("com.google.mlkit:text-recognition:16.0.1")
    // On-device AI editor: face-following 9:16 auto reframe (~6.9 MB bundled, zero network).
    implementation("com.google.mlkit:face-detection:16.1.7")
    // On-device person-only clip filter: Pose Detection + Selfie Segmentation (zero network).
    implementation("com.google.mlkit:pose-detection:18.0.0-beta5")
    implementation("com.google.mlkit:segmentation-selfie:16.0.0-beta6")
    implementation("cz.adaptech.tesseract4android:tesseract4android:4.9.0")
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")

    implementation("androidx.datastore:datastore-preferences:1.1.7")
    implementation("androidx.glance:glance-appwidget:1.2.0")
    implementation("androidx.glance:glance-material3:1.2.0")

    // Embedded Wireless Debugging ADB client (Apache-2.0 option) and Conscrypt TLSv1.3 provider.
    implementation(libs.libadb.android)
    implementation(libs.conscrypt.android)

    testImplementation("junit:junit:4.13.2")
    testImplementation(platform("org.junit:junit-bom:5.11.4"))
    testImplementation("org.junit.vintage:junit-vintage-engine")
    testImplementation("org.junit.platform:junit-platform-launcher")
    testImplementation(composeBom)
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    testImplementation("androidx.test:core-ktx:1.6.1")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("androidx.work:work-testing:2.10.0")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    testImplementation("io.github.takahirom.roborazzi:roborazzi:1.32.2")
    testImplementation("io.github.takahirom.roborazzi:roborazzi-compose:1.32.2")
}

configurations.matching { it.name.contains("UnitTest", ignoreCase = true) }.configureEach {
    // Android APKs bundle conscrypt-android for on-device TLSv1.3 ADB pairing, while JVM
    // Robolectric unit tests must keep Robolectric's conscrypt-openjdk-uber native binaries.
    exclude(group = "org.conscrypt", module = "conscrypt-android")
}

apply(from = rootProject.file("gradle/mega-toolkit.gradle.kts"))
