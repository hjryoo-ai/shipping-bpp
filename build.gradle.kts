import org.springframework.boot.gradle.plugin.SpringBootPlugin

// Starter names follow the Spring Boot 4.2.0 reference documentation.
// Verified in milestone M0: every coordinate resolves from Maven Central and ./gradlew build passes.

plugins {
    java
    id("org.springframework.boot") version "4.2.0"
}

group = "com.example"
version = "0.1.0-SNAPSHOT"

java {
    toolchain {
        // 27 is the latest GA release. Use 25 for the LTS baseline; no code change is needed.
        // See docs/adr/0002-java-27-spring-boot-4-2.md.
        languageVersion = JavaLanguageVersion.of(27)
    }
}

repositories {
    mavenCentral()
}

val springModulithVersion = "2.2.0"

dependencies {
    // Versions come from these two BOMs. Do not put versions on managed dependencies.
    implementation(platform(SpringBootPlugin.BOM_COORDINATES))
    implementation(platform("org.springframework.modulith:spring-modulith-bom:$springModulithVersion"))

    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    implementation("org.springframework.boot:spring-boot-starter-data-jpa")
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    implementation("org.springframework.boot:spring-boot-starter-batch-jdbc")
    implementation("org.springframework.boot:spring-boot-starter-security-oauth2-resource-server")
    implementation("org.springframework.boot:spring-boot-starter-restclient")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("org.springframework.boot:spring-boot-starter-opentelemetry")
    implementation("org.springframework.modulith:spring-modulith-starter-core")
    implementation("org.flywaydb:flyway-database-postgresql")
    runtimeOnly("org.postgresql:postgresql")

    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation("org.springframework.boot:spring-boot-starter-data-jpa-test")
    testImplementation("org.springframework.boot:spring-boot-starter-batch-jdbc-test")
    testImplementation("org.springframework.boot:spring-boot-starter-security-test")
    testImplementation("org.springframework.boot:spring-boot-starter-restclient-test")
    testImplementation("org.springframework.boot:spring-boot-testcontainers")
    testImplementation("org.springframework.modulith:spring-modulith-starter-test")
    testImplementation("org.testcontainers:testcontainers-junit-jupiter")
    testImplementation("org.testcontainers:testcontainers-postgresql")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
}

// The API contract and the reference SQL are read by tests from the classpath under contract/.
tasks.processTestResources {
    from("docs") {
        include("openapi.yaml")
        include("sql/**")
        into("contract")
    }
}

// Prints a JWT for the local profile, signed with BPP_LOCAL_JWT_SECRET. The tool lives in src/test only.
// Usage: ./gradlew -q localJwt --args='alice bpp.read bpp.plan.write'
tasks.register<JavaExec>("localJwt") {
    group = "application"
    description = "Prints a JWT for the local profile (needs BPP_LOCAL_JWT_SECRET)."
    classpath = sourceSets["test"].runtimeClasspath
    mainClass = "com.example.bpp.support.LocalJwtTool"
}
