// Pure Kotlin Multiplatform domain module (phase 1 of docs/ios-port.md):
// hosts the JVM-pure core/ moved out of :app. Targets: android + jvm +
// iOS device/simulator (phase 2 foundation — compiled and unit-tested on a
// macOS host via scripts/ios-test.sh, never inside Docker).
//
// AGP 9 note: org.jetbrains.kotlin.multiplatform is NOT compatible with
// com.android.library (built-in Kotlin conflict). The android target uses
// com.android.kotlin.multiplatform.library, and namespace/compileSdk/minSdk
// are configured in the androidLibrary block below — there is no top-level
// android { } block in this module.
plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kmp.library)
    alias(libs.plugins.ksp)
    alias(libs.plugins.androidx.room)
    alias(libs.plugins.ktlint)
    alias(libs.plugins.detekt)
}

// Apple targets build only on a macOS host. Declaring them on the linux
// Docker host is dead weight (K/N disables them with warnings) AND breaks
// the global lint aggregate there: ktlint's per-source-set check tasks for
// iOS pull in KSP task creation (kspTestKotlinIosArm64), which fails with
// "Unknown host target: linux aarch64". Conditional declaration keeps Docker
// green and makes the macOS host authoritative for iOS (scripts/ios-test.sh).
val isMacHost = System.getProperty("os.name").lowercase().contains("mac")

kotlin {
    androidLibrary {
        namespace = "com.carcarehelper.app.shared"
        // 37.1 — minor SDK releases need the CompileSdkSpec block (int cannot
        // express the minor); same form as :app (AGP 8.13+). Keep in sync with
        // docker/Dockerfile.
        compileSdk {
            version =
                release(37) {
                    minorApiLevel = 1
                }
        }
        minSdk = 26
    }

    jvm()

    // Phase 2 foundation (docs/ios-port.md §7): standard Apple presets, no
    // cocoapods — phase 3 uses DIRECT integration (embedAndSign script phase
    // in the xcodegen-generated Xcode project). Kotlin/Native targets do not
    // build in the linux Docker image — gradle for them runs on the host only
    // through scripts/ios-*.sh (see AGENTS.md rule 1).
    if (isMacHost) {
        val iosDevice = iosArm64()
        val iosSimulator = iosSimulatorArm64()
        // Static framework per the SPM/direct-integration guidance: dynamic
        // frameworks have known linking edge cases. baseName is the Swift
        // import name: `import Shared`.
        listOf(iosDevice, iosSimulator).forEach { target ->
            target.binaries.framework {
                baseName = "Shared"
                isStatic = true
            }
        }
    }

    sourceSets {
        commonMain.dependencies {
            // core/Concurrency.kt catches CancellationException; coroutines
            // used to reach :app transitively, now pinned explicitly here.
            implementation(libs.kotlinx.coroutines.core)
            // data/importing MyCarJsonParser: JSON tree navigation moved from
            // :app with the rest of the import pipeline (phase 4 of
            // docs/ios-port.md). Same catalog artifact :app already used, no
            // serialization compiler plugin — @Serializable codegen stays off.
            implementation(libs.kotlinx.serialization.json)
            // core/ date-time types and data/export ISO date cells + zip
            // manifest timestamp: java.time is JVM-only, kotlinx-datetime is
            // the commonMain replacement (phase-2 iOS prerequisite).
            implementation(libs.kotlinx.datetime)
            // data/db (Room-KMP, phase 2 of docs/ios-port.md): entities,
            // DAOs, CarCareDatabase + migrations 1→8 live in commonMain.
            // room-runtime 2.8.5 is multiplatform; the Android app keeps its
            // framework-SQLite builder in :app, unchanged.
            implementation(libs.room.runtime)
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
            // data/importing LegacyImporterTest runs the suspend import()
            // pipeline; same catalog artifact :app's JVM tests already use.
            implementation(libs.kotlinx.coroutines.test)
        }
        // iOS-only SQLite driver (docs/ios-port.md §4): Room on iOS runs on
        // the bundled engine (binary-compatible carcare.db with the Android
        // backups); Android stays on its framework-SQLite builder, unchanged.
        // iosMain is a default-hierarchy intermediate source set: on the macOS
        // host it is created LAZILY (after this script body has run — getByName
        // here fails with "not found"), and on the linux Docker host it is
        // never created at all (iOS targets are declared under isMacHost
        // only), where the generated iosMain accessor wouldn't even compile
        // into the build script. configureEach defers until the source set
        // actually appears; the name check makes it a no-op on hosts without
        // iOS targets. The dependency reaches both iOS targets through the
        // default-hierarchy leaf → iosMain edges.
        configureEach {
            if (name == "iosMain") {
                dependencies {
                    implementation(libs.sqlite.bundled)
                }
            }
        }
    }
}

// Room compiler for every target compilation — one entry PER DECLARED TARGET:
// KSP 2.3.x makes a top-level `ksp(...)` configuration a hard error in KMP
// modules ("deprecated in Kotlin Multiplatform projects"), so despite the
// plain `ksp(...)` snippet in the Room multiplatform docs, per-target
// add("ksp<target>", ...) is the working form here. A missing entry is
// silent until runtime: that target builds but gets no generated
// CarCareDatabase_Impl. The iOS entries go with the iOS targets — macOS host
// only (the ksp<target> configurations do not exist when the targets are
// not declared, so add() would fail on the linux Docker host).
dependencies {
    add("kspAndroid", libs.room.compiler)
    add("kspJvm", libs.room.compiler)
    if (isMacHost) {
        add("kspIosArm64", libs.room.compiler)
        add("kspIosSimulatorArm64", libs.room.compiler)
    }
}

// Schema snapshots (exportSchema = true on @Database) land in shared/schemas,
// keeping the committed 1.json…8.json history continuous after the git mv
// from app/schemas. The androidx.room Gradle plugin sets the KSP arg for
// every compilation, which a hand-written ksp { arg(...) } cannot do across
// KMP source sets.
room {
    schemaDirectory("$projectDir/schemas")
}

detekt {
    buildUponDefaultConfig = true
    config.setFrom(files("$rootDir/detekt.yml"))
}

// Room's KSP processor generates *_Impl sources under build/generated/ksp and
// registers that directory into KMP source sets (e.g. jvmMain, ios*Main), so
// ktlint's per-source-set tasks see those files at execution time. String
// exclude patterns ("**/generated/**") are matched relative to each source root
// — and the KSP output dir IS a source root, so they never match. Using the
// Spec<FileTreeElement> overload of ktlint { filter { exclude { ... } } }
// configures PatternFilterable on every BaseKtLintCheckTask (check + format,
// all source sets) and evaluates lazily against each file's full path after KSP
// runs. Keep generatedDir as a local val inside ktlint { } so the Spec lambda
// captures only a plain File and never the Gradle script object (config cache).
ktlint {
    val generatedDir =
        layout.buildDirectory
            .dir("generated")
            .get()
            .asFile
    filter {
        exclude { element -> element.file.startsWith(generatedDir) }
    }
}

// On a KMP module detekt's aggregate task wires up JVM/Android source sets
// only and reports NO-SOURCE. Point it at the Kotlin source trees explicitly
// so shared/ stays under the same detekt gate as :app (same detekt.yml,
// maxIssues = 0).
tasks.withType<io.gitlab.arturbosch.detekt.Detekt>().configureEach {
    setSource(fileTree("$projectDir/src") { include("**/*.kt") })
}
