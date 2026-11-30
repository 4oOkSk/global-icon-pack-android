import com.android.build.api.dsl.ApplicationExtension
import com.github.jk1.license.render.SimpleHtmlReportRenderer
import java.util.Properties
import org.gradle.kotlin.dsl.configure
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.compose.compiler)
  alias(libs.plugins.dependency.license.report)
  alias(libs.plugins.jetbrains.kotlin.serialization)
  id("kotlin-parcelize")
}

extensions.configure<ApplicationExtension> {
  namespace = "com.richardluo.globalIconPack"
  compileSdk = 37

  val versionProps = Properties().apply {
    rootProject.file("version.properties").inputStream().use { load(it) }
  }
  val major = versionProps["majorVersion"].toString().toInt()
  val minor = versionProps["minorVersion"].toString().toInt()
  val patch = versionProps["patchVersion"].toString().toInt()
  val upstreamVersionCode = major * 10000 + minor * 100 + patch
  val forkRevision = versionProps.getProperty("forkRevision")

  defaultConfig {
    applicationId = "com.richardluo.globalIconPack"
    minSdk = 27
    targetSdk = 37
    versionCode = versionProps.getProperty("forkVersionCode")?.toInt()
      ?: forkRevision?.let { upstreamVersionCode * 100 + it.toInt() }
      ?: upstreamVersionCode
    versionName = "$major.$minor.$patch" + forkRevision?.let { "-fork.$it" }.orEmpty()

    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
  }

  signingConfigs {
    val propsFile = rootProject.file("keystore.properties")
    if (propsFile.exists() && propsFile.length() > 0L) {
      val keystoreProps = Properties().apply { propsFile.inputStream().use { load(it) } }
      val requiredKeys = listOf("keyAlias", "keyPassword", "storeFile", "storePassword")
      val missingKeys = requiredKeys.filter { keystoreProps.getProperty(it).isNullOrBlank() }
      if (missingKeys.isNotEmpty()) {
        throw GradleException("Missing required values in keystore.properties: ${missingKeys.joinToString()}")
      }
      create("release") {
        keyAlias = keystoreProps.getProperty("keyAlias")
        keyPassword = keystoreProps.getProperty("keyPassword")
        storeFile = file(keystoreProps.getProperty("storeFile"))
        storePassword = keystoreProps.getProperty("storePassword")
      }
    }
  }

  buildTypes {
    getByName("release") {
      isMinifyEnabled = true
      isShrinkResources = true
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
      signingConfig = signingConfigs.findByName("release")
    }
    create("debugApp") {
      applicationIdSuffix = ".fork"
      isDebuggable = true
      signingConfig = signingConfigs.getByName("debug")
      isDefault = true
    }
  }

  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }

  buildFeatures {
    buildConfig = true
    compose = true
  }
  androidResources {
    @Suppress("UnstableApiUsage")
    generateLocaleConfig = true
  }

  dependenciesInfo {
    // Disables dependency metadata when building APKs.
    includeInApk = false
    // Disables dependency metadata when building Android App Bundles.
    includeInBundle = false
  }
}

kotlin { compilerOptions { jvmTarget = JvmTarget.JVM_17 } }

tasks.register("printVersion") {
  description = "printVersion"
  doLast {
    val androidExt = project.extensions.getByType(ApplicationExtension::class.java)
    println(androidExt.defaultConfig.versionName)
  }
}

dependencies {
  compileOnly(libs.libxposed.api)
  testImplementation(libs.junit)
  implementation(libs.libxposed.service)
  implementation(libs.core.ktx)
  implementation(libs.activity)
  implementation(libs.viewmodel)
  implementation(libs.viewmodel.savedstate)
  implementation(libs.compose.foundation)
  implementation(libs.preference)
  implementation(libs.material3)
  implementation(libs.material.icons.extended)
  implementation(libs.libsu)
  implementation(libs.documentfile)
  implementation(libs.hiddenapibypass)
  implementation(libs.navigation3.ui)
  implementation(libs.navigation3.runtime)
  implementation(libs.lifecycle.viewmodel.navigation3)
  implementation(libs.reorderable)
  implementation(libs.ui.tooling.preview)
  "debugAppImplementation"(libs.ui.tooling)
}

licenseReport {
  outputDir = project.layout.projectDirectory.dir("../licenses").asFile.path
  renderers = arrayOf(SimpleHtmlReportRenderer("third-party-libs.html"))
}
