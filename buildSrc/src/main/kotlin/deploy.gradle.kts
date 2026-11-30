import groovy.util.Node
import groovy.util.NodeList
import java.net.URI
import org.gradle.api.artifacts.result.ResolvedDependencyResult
import org.gradle.api.artifacts.result.UnresolvedDependencyResult
import org.gradle.api.attributes.Category

plugins.apply("java-library")
plugins.apply("maven-publish")
plugins.apply("signing")

configure<JavaPluginExtension> {
    withSourcesJar()
    withJavadocJar()
}

tasks.withType<GenerateMavenPom>().configureEach {
    notCompatibleWithConfigurationCache("Spring dependency management customizes the POM using the project")
}

val origin = providers.exec {
    workingDir(rootDir)
    commandLine("git", "config", "--get", "remote.origin.url")
}.standardOutput.asText.map { output ->
    val remote = output.trim()
    // Normalize Git's scp-style SSH syntax (git@host:owner/repo) before parsing.
    val uri = if ("://" in remote) URI(remote) else {
        require(':' in remote) { "Expected an HTTPS or SSH Git origin for publishing" }
        URI("ssh://" + remote.replaceFirst(':', '/'))
    }
    require(uri.host != null && !uri.path.isNullOrBlank() && uri.path != "/") {
        "Expected a Git origin with a host and repository path for publishing"
    }
    uri
}

val projectUrl = origin.map {
    val path = it.path.trimEnd('/').removeSuffix(".git")
    URI("https", null, it.host, if (it.scheme == "https") it.port else -1, path, null, null).toASCIIString()
}
val developerConnectionUrl = origin.map {
    val path = it.path.trimEnd('/').removeSuffix(".git") + ".git"
    val ssh = URI("ssh", "git", it.host, if (it.scheme == "ssh") it.port else -1, path, null, null)
    "scm:git:${ssh.toASCIIString()}"
}

fun directDependencies(name: String) = configurations.named(name).flatMap {
    it.incoming.resolutionResult.rootComponent
}.map { root ->
    root.dependencies.filterNot { it.isConstraint }.mapNotNull { dependency ->
        when (dependency) {
            is ResolvedDependencyResult -> when (dependency.resolvedVariant.attributes.getAttribute(Category.CATEGORY_ATTRIBUTE)?.name) {
                Category.REGULAR_PLATFORM, Category.ENFORCED_PLATFORM -> null
                else -> dependency.selected.moduleVersion
            }
            is UnresolvedDependencyResult -> throw dependency.failure
            else -> error("Unexpected dependency result: $dependency")
        }
    }
}

val optionalDeps = directDependencies("optional")
val providedDeps = directDependencies("provided")

configure<PublishingExtension> {
    publications {
        register<MavenPublication>("maven") {
            from(components["java"])

            // see https://docs.gradle.org/current/userguide/publishing_maven.html
            versionMapping {
                usage("java-api") {
                    fromResolutionOf("runtimeClasspath")
                }
                usage("java-runtime") {
                    fromResolutionResult()
                }
            }
            pom {
                url.set(projectUrl)
                name.set(project.name)
                description.set(project.description ?: project.name)
                licenses {
                    license {
                        name.set("MIT License")
                        url.set("https://opensource.org/license/mit")
                        distribution.set("repo")
                    }
                }
                developers {
                    developer {
                        id.set("Freeman")
                        name.set("Freeman Liu")
                        email.set("llw599502537@gmail.com")
                    }
                }
                scm {
                    connection.set(projectUrl.map { "scm:git:$it.git" })
                    developerConnection.set(developerConnectionUrl)
                    url.set(projectUrl)
                }
                withXml {
                    val nodes = asNode().get("dependencies") as NodeList
                    val dependencies = nodes.firstOrNull() as? Node ?: asNode().appendNode("dependencies")
                    fun appendDependency(dep: ModuleVersionIdentifier, key: String, value: String) {
                        val node = dependencies.appendNode("dependency")
                        node.appendNode("groupId", dep.group)
                        node.appendNode("artifactId", dep.name)
                        node.appendNode("version", dep.version)
                        node.appendNode(key, value)
                    }
                    optionalDeps.get().forEach { appendDependency(it, "optional", "true") }
                    providedDeps.get().forEach { appendDependency(it, "scope", "provided") }
                }
            }
        }
    }

    repositories {
        maven {
            if (project.version.toString().endsWith("-SNAPSHOT")) {
                url = uri("https://central.sonatype.com/repository/maven-snapshots")
                credentials {
                    username = System.getenv("MAVENCENTRAL_USERNAME")
                    password = System.getenv("MAVENCENTRAL_PASSWORD")
                }
            } else {
                url = uri(layout.buildDirectory.dir("repo"))
            }
        }
    }
}

configure<SigningExtension> {
    if (!version.toString().endsWith("-SNAPSHOT")) {
        val signingKey = System.getenv("GPG_SECRET_KEY")
        val signingPassphrase = System.getenv("GPG_PASSPHRASE")
        if (signingKey == null || signingPassphrase == null) {
            throw GradleException("Need to set GPG_SECRET_KEY and GPG_PASSPHRASE env for signing.")
        }
        useInMemoryPgpKeys(signingKey, signingPassphrase)
        sign(extensions.getByType<PublishingExtension>().publications["maven"])
    }
}
