plugins {
    id("deploy")
}

description = "Module 1"

dependencies {
    api("org.jspecify:jspecify")
    api("org.springframework.boot:spring-boot-starter")

    optional("org.springframework.boot:spring-boot-starter-web")
}
