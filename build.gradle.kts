import io.spring.gradle.dependencymanagement.dsl.DependencyManagementExtension
import net.ltgt.gradle.errorprone.errorprone
import org.springframework.boot.gradle.plugin.SpringBootPlugin

plugins {
    id("org.springframework.boot") apply false
    id("com.diffplug.spotless") apply false
    id("net.ltgt.errorprone") apply false
    id("io.github.danielliu1123.deployer")
}

val errorProneCoreVersion: String = providers.gradleProperty("errorProneCoreVersion").get()
val nullAwayVersion: String = providers.gradleProperty("nullAwayVersion").get()

deploy {
    dirs = subprojects.map { it.layout.buildDirectory.dir("repo").get().asFile }.filter { it.exists() }
    username = System.getenv("MAVENCENTRAL_USERNAME")
    password = System.getenv("MAVENCENTRAL_PASSWORD")
    publishingType = io.github.danielliu1123.deployer.PublishingType.WAIT_FOR_PUBLISHED
}

subprojects {
    plugins.apply("java-library")
    plugins.apply("io.spring.dependency-management")

    configure<DependencyManagementExtension> {
        imports {
            mavenBom(SpringBootPlugin.BOM_COORDINATES)
        }
        generatedPomCustomization {
            setEnabled(false)
        }
    }

    configure<JavaPluginExtension> {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    tasks.withType<JavaCompile>().configureEach {
        options.compilerArgs.addAll(listOf("-parameters", "-XDaddTypeAnnotationsToSymbol=true"))
        options.encoding = "UTF-8"
    }

    tasks.withType<Javadoc>().configureEach {
        // Suppress warnings about missing Javadoc comments
        (options as CoreJavadocOptions).addStringOption("Xdoclint:none", "-quiet")
    }

    val optional = configurations.create("optional")
    val provided = configurations.create("provided")
    configurations.named("compileOnly") { extendsFrom(optional, provided) }
    configurations.named("testImplementation") { extendsFrom(optional, provided) }

    repositories {
        mavenLocal()
        mavenCentral()
    }

    dependencies {
        add("compileOnly", "org.projectlombok:lombok")
        add("annotationProcessor", "org.projectlombok:lombok")
        add("testCompileOnly", "org.projectlombok:lombok")
        add("testAnnotationProcessor", "org.projectlombok:lombok")

        add("testImplementation", "org.springframework.boot:spring-boot-starter-test")
        add("testRuntimeOnly", "org.junit.platform:junit-platform-launcher")
    }

    tasks.withType<Test>().configureEach {
        useJUnitPlatform()
        jvmArgs("-XX:+EnableDynamicAgentLoading")
    }

    plugins.apply("com.diffplug.spotless")
    configure<com.diffplug.gradle.spotless.SpotlessExtension> {
        java {
            targetExclude("**/generated/**")

            toggleOffOn()
            removeUnusedImports()
            forbidWildcardImports()
            importOrder()
            formatAnnotations()
            trimTrailingWhitespace()
            endWithNewline()
            palantirJavaFormat()
        }
    }

    plugins.apply("net.ltgt.errorprone")
    dependencies {
        add("errorprone", "com.google.errorprone:error_prone_core:$errorProneCoreVersion")
        add("errorprone", "com.uber.nullaway:nullaway:$nullAwayVersion")
    }
    tasks.withType<JavaCompile>().configureEach {
        options.errorprone {
            isEnabled = project.findProperty("errorprone.enabled")?.toString()?.toBoolean() != false
            // https://github.com/tbroyer/gradle-errorprone-plugin?tab=readme-ov-file#properties
            excludedPaths = ".*/generated/.*"
            // https://github.com/uber/NullAway/wiki/Configuration
            check("NullAway", net.ltgt.gradle.errorprone.CheckSeverity.ERROR)
            option("NullAway:AnnotatedPackages", "com.example")
            option("NullAway:HandleTestAssertionLibraries", "true")
        }
    }
}
